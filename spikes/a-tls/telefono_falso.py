"""Prueba de punta a punta sin teléfono: hace de KDE Connect en Android, primero mal y después bien.
Uso: python3 -I telefono_falso.py <binario>. Todo por 127.0.0.1, tarda unos segundos.
El anuncio va al puerto 9 porque el KDE Connect de la PC también escucha en loopback y contestaría."""
import json, os, re, socket, ssl, subprocess, sys, tempfile, threading, time

ID, OTHER = "a" * 32, "b" * 32
tmp = tempfile.TemporaryDirectory()
state = os.path.join(tmp.name, "estado")
os.mkdir(state, 0o700)


def cert(name, cn):
    path = os.path.join(tmp.name, name)
    subprocess.run(["openssl", "req", "-x509", "-newkey", "ec", "-pkeyopt", "ec_paramgen_curve:P-256", "-nodes", "-days", "9",
                    "-subj", f"/CN={cn}", "-keyout", path + ".key", "-out", path], check=True, capture_output=True)
    return path


good, thief, wrong_cn = cert("bueno", ID), cert("ladron", ID), cert("otro", OTHER)


def packet(kind, **body):
    return json.dumps({"id": 1, "type": "kdeconnect." + kind, "body": body}).encode() + b"\n"


def start():
    env = {**os.environ, "AESY_STATE": state}
    p = subprocess.Popen([sys.argv[1], "127.0.0.1:9"], env=env, stderr=subprocess.PIPE, text=True)
    log, got = [], threading.Condition()

    def pump():
        for line in p.stderr:
            with got:
                log.append(line.strip())
                got.notify_all()
    threading.Thread(target=pump, daemon=True).start()

    def expect(text, since=0):
        with got:
            assert got.wait_for(lambda: any(text in l for l in log[since:]), 15), (text, log[since:])
            return next(l for l in log[since:] if text in l)
    port = int(re.search(r"puerto (\d+)", expect("puerto"))[1])
    return p, port, expect, log


def connect(port, identity=None, raw=None):
    s = socket.create_connection(("127.0.0.1", port), 5)
    s.settimeout(8)
    me = open(os.path.join(state, "device_id")).read()
    s.sendall(raw if raw is not None else packet("identity", **{"deviceId": ID, "deviceName": "Falso", "protocolVersion": 8,
              "targetDeviceId": me, "targetProtocolVersion": "8", **(identity or {})}))
    return s


def tls(s, path):
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ctx.load_cert_chain(path, path + ".key")
    ctx.verify_mode = ssl.CERT_REQUIRED
    ctx.load_verify_locations(os.path.join(state, "identity.pem"))
    return ctx.wrap_socket(s, server_side=True)


def attack(name, expected, run):
    since = len(log)
    try:
        run()
    except (OSError, ssl.SSLError):
        pass
    print("OK", name, "->", expect(expected, since))
    assert not [f for f in os.listdir(state) if f.endswith(".der") and first], "guardó algo sin emparejar"


def session(path, inner=ID):
    c = tls(connect(port), path)
    f = c.makefile("rb")
    c.sendall(packet("identity", deviceId=inner, deviceName="Falso", protocolVersion=8))
    assert json.loads(f.readline())["type"] == "kdeconnect.identity"
    return c, f


first = True
p, port, expect, log = start()
attack("LI-1 identidad de 1 MB sin fin de línea", "línea demasiado larga", lambda: connect(port, raw=b"x" * 1_000_000).recv(1))
attack("ID-2 versión 7", "identidad inválida", lambda: connect(port, {"protocolVersion": 7}).recv(1))
attack("ID-5 ID con ruta", "identidad inválida", lambda: connect(port, {"deviceId": "../" * 11}).recv(1))
attack("ID-1 dirigida a otro equipo", "identidad inválida", lambda: connect(port, {"targetDeviceId": OTHER}).recv(1))
attack("LI-1 identidad de 8193 bytes", "línea demasiado larga", lambda: connect(port, raw=b"x" * 8193).recv(1))
attack("ID-1 el remoto dice ser esta PC", "identidad inválida", lambda: connect(port, {"deviceId": open(os.path.join(state, "device_id")).read()}).recv(1))
attack("ID-1 el certificado dice otro ID", "el ID no coincide", lambda: session(wrong_cn)[1].readline())
attack("ID-1 CVE-2025-66270 el ID cambia dentro de TLS", "el ID no coincide", lambda: session(good, OTHER)[1].readline())
attack("ID-4 basura en vez de TLS", "TLS inválido", lambda: connect(port).sendall(b"\x00" * 64))


def reject():
    c, f = session(good)
    assert json.loads(f.readline())["type"] == "kdeconnect.pair"
    c.sendall(packet("pair", pair=False))


def silent():
    began = time.monotonic()
    connect(port, raw=b"").recv(1)
    took = time.monotonic() - began
    assert 4.5 < took < 6, took


def early_ping():
    c, f = session(good)
    assert json.loads(f.readline())["type"] == "kdeconnect.pair"
    c.sendall(packet("ping"))
    assert f.readline() == b""


attack("NA-3 un ping antes de emparejar", "paquete fuera de lugar", early_ping)
attack("LI-2 conexión muda", "Se agotó el tiempo", silent)
pin = os.path.join(state, ID + ".der")


def race():
    c, f = session(good)
    assert json.loads(f.readline())["type"] == "kdeconnect.pair"
    with open(pin, "wb") as out:  # otra instancia terminó de emparejar primero
        out.write(b"otro")
    c.sendall(packet("pair", pair=True))
    assert f.readline() == b""


first = False
attack("ID-3 no pisa un certificado guardado", "File exists", race)
assert open(pin, "rb").read() == b"otro"
os.remove(pin)
open(pin, "wb").close()
attack("ID-3 un certificado guardado vacío no abre la puerta", "el ID no coincide", lambda: connect(port).recv(1))
os.remove(pin)
first = True
attack("el teléfono rechaza", "rechazó", reject)
assert p.wait(5) == 1

p, port, expect, log = start()
c, f = session(good)
request = json.loads(f.readline())
assert request["type"] == "kdeconnect.pair" and request["body"]["pair"] is True
code = re.search(r"CODIGO (\w+)", expect("CODIGO"))[1]


def spki(path):
    pub = subprocess.run(["openssl", "x509", "-in", path, "-noout", "-pubkey"], capture_output=True, check=True).stdout
    return subprocess.run(["openssl", "pkey", "-pubin", "-outform", "DER"], input=pub, capture_output=True, check=True).stdout


import hashlib
keys = sorted([spki(good), spki(os.path.join(state, "identity.pem"))], reverse=True)
want = hashlib.sha256(b"".join(keys) + str(request["body"]["timestamp"]).encode()).hexdigest()[:8].upper()
assert code == want, (code, want)
print("OK PA-1 código", code, "igual al calculado con openssl y hashlib")
c.sendall(packet("pair", pair=True))
assert json.loads(f.readline())["type"] == "kdeconnect.ping"
c.sendall(packet("ping"))
assert p.wait(5) == 0
print("OK emparejado y ping en los dos sentidos")

first = False
p, port, expect, log = start()
attack("ID-3 mismo ID con otra clave", "BLOQUEADO", lambda: session(thief)[1].readline())
c, f = session(good)
expect("igual al guardado")
assert json.loads(f.readline())["type"] == "kdeconnect.ping", "pidió emparejar de nuevo"
c.sendall(packet("ping"))
assert p.wait(5) == 0
print("OK reconexión con el certificado fijado")
