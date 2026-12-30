#!/usr/bin/env bash
# Pruebas adversariales del daemon y la CLI en redes aisladas:
#   pruebas/red.sh pruebas/hostil.sh
set -u

fallas=0
ok()  { echo "OK    $1"; }
mal() { echo "FALLA $1${2:+ ($2)}"; fallas=$((fallas + 1)); }

a() { XDG_RUNTIME_DIR=$tmp/a aesy "$@"; }
b() { XDG_RUNTIME_DIR=$tmp/b aesy "$@"; }

prender_a() {
    XDG_RUNTIME_DIR=$tmp/a AESY_STATE=$tmp/a/s AESY_NAME=Uno AESY_DOWNLOADS=$tmp/a/bajadas \
        aesyd 2>>"$tmp/a.log" &
    pa=$!
}
prender_b() {
    nsenter --net="/proc/$otra/ns/net" --preserve-credentials -- \
        env XDG_RUNTIME_DIR="$tmp/b" AESY_STATE="$tmp/b/s" AESY_NAME=Dos AESY_DOWNLOADS="$tmp/b/bajadas" \
        "$(command -v aesyd)" 2>>"$tmp/b.log" &
    pb=$!
}
hasta() {
    local n=$1; shift
    for _ in $(seq "$n"); do
        if "$@" >/dev/null 2>&1; then return 0; fi
        sleep 0.02
    done
    return 1
}
ve() { "$1" devices 2>/dev/null | grep -q "\"$2\"  $3"; }

mkdir -m 700 "$tmp/a" "$tmp/b" "$tmp/a/bajadas" "$tmp/b/bajadas"

# --- Caso 1: LO-1 permisos con umask 0000 ---
umask 0000
prender_a
umask 0022
prender_b

hasta 300 ve a Dos 'sin emparejar' || { mal "arranque: no se vieron"; exit 1; }
a pair Dos >/dev/null
hasta 200 bash -c "XDG_RUNTIME_DIR=$tmp/b aesy devices | grep -q 'código'"
codigo=$(b devices | sed -n 's/.*código \([0-9A-F]*\).*/\1/p' | head -n1)
b confirm Uno "$codigo" >/dev/null
a confirm Dos "$codigo" >/dev/null
hasta 200 ve a Dos conectado || { mal "no se emparejaron"; exit 1; }

perm_dir=$(stat -c '%a' "$tmp/a/s" 2>/dev/null || echo "missing")
perm_id=$(stat -c '%a' "$tmp/a/s/device_id" 2>/dev/null || echo "missing")
perm_pem=$(stat -c '%a' "$tmp/a/s/identity.pem" 2>/dev/null || echo "missing")
perm_dev=$(stat -c '%a' "$tmp/a/s/devices.json" 2>/dev/null || echo "missing")
if [[ "$perm_dir" == "700" && "$perm_id" == "600" && "$perm_pem" == "600" && "$perm_dev" == "600" ]]; then
    ok "LO-1: permisos con umask 0000 (dir=$perm_dir id=$perm_id pem=$perm_pem dev=$perm_dev)"
else
    mal "LO-1: permisos con umask 0000" "dir=$perm_dir id=$perm_id pem=$perm_pem dev=$perm_dev"
fi

id_a=$(cat "$tmp/a/s/device_id")
id_b=$(cat "$tmp/b/s/device_id")
port_a=$(grep -oE 'Escucho en el puerto [0-9]+' "$tmp/a.log" | tail -n1 | grep -oE '[0-9]+')

# Bajamos B mientras el script hostil usa la red B con la identidad real de B.
kill "$pb" 2>/dev/null || true
wait "$pb" 2>/dev/null || true
sleep 0.6

# --- Caso 2: Pruebas adversariales de red/TLS/archivos/IPC en Python ---
rc_py=0
en_b python3 - "$tmp" "$id_a" "$port_a" "$pa" <<'PYEOF' || rc_py=$?
import hashlib, json, os, shutil, socket, ssl, subprocess, sys, tempfile, time

tmp, id_a, port_a, pa_str = sys.argv[1], sys.argv[2], int(sys.argv[3]), sys.argv[4]
pa = int(pa_str)
host_a = "10.77.0.1"
sock_a = os.path.join(tmp, "a", "aesy.sock")
dl_a = os.path.join(tmp, "a", "bajadas")
state_b = os.path.join(tmp, "b", "s")
id_b = open(os.path.join(state_b, "device_id")).read().strip()

fallas_py = 0

def ok(name):
    print(f"OK    {name}")

def mal(name, detail=""):
    global fallas_py
    fallas_py += 1
    print(f"FALLA {name}" + (f" ({detail})" if detail else ""))

def ipc_req(req, timeout=3.0):
    s = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
    s.settimeout(timeout)
    s.connect(sock_a)
    s.sendall((json.dumps(req) + "\n").encode())
    buf = b""
    while b"\n" not in buf:
        c = s.recv(65536)
        if not c:
            break
        buf += c
    s.close()
    return json.loads(buf.split(b"\n", 1)[0].decode()) if buf else None

def count_fds(pid):
    try:
        return len(os.listdir(f"/proc/{pid}/fd"))
    except OSError:
        return -1

def cpu_ticks(pid):
    try:
        parts = open(f"/proc/{pid}/stat").read().split()
        return int(parts[13]) + int(parts[14])
    except Exception:
        return -1

def make_fake_identity(dev_id):
    d = tempfile.mkdtemp(prefix="aesy_fake_")
    pem = os.path.join(d, "id.pem")
    subprocess.check_call([
        "openssl", "req", "-x509", "-newkey", "ec",
        "-pkeyopt", "ec_paramgen_curve:prime256v1",
        "-nodes", "-keyout", pem, "-out", pem,
        "-days", "10", "-subj", f"/CN={dev_id}"
    ], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    return d, pem

def make_server_ssl_ctx(pem_path):
    # En KDE Connect / Aesy, quien llama por TCP es servidor TLS y quien acepta es cliente TLS.
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ctx.check_hostname = False
    ctx.verify_mode = ssl.CERT_OPTIONAL
    ctx.minimum_version = ssl.TLSVersion.TLSv1_2
    ctx.load_cert_chain(certfile=pem_path, keyfile=pem_path)
    # Aceptamos autofirmado del peer en la prueba (OpenSSL requiere callback o verify_mode=CERT_NONE).
    # Usamos CERT_NONE con Python ssl porque no hay callback de verify en stdlib; el daemon igual manda su cert.
    ctx.verify_mode = ssl.CERT_NONE
    return ctx

def hello_line(my_id, name, target_id=None, target_ver=8):
    body = {
        "deviceId": my_id,
        "deviceName": name,
        "deviceType": "desktop",
        "protocolVersion": 8,
        "incomingCapabilities": ["kdeconnect.ping", "kdeconnect.share.request", "aesy.files"],
        "outgoingCapabilities": ["kdeconnect.ping", "kdeconnect.share.request", "aesy.files"],
    }
    if target_id is not None:
        body["targetDeviceId"] = target_id
        body["targetProtocolVersion"] = target_ver
    return (json.dumps({"id": int(time.time()*1000), "type": "kdeconnect.identity", "body": body}) + "\n").encode()

def connect_tls_open(my_id, name, pem, timeout=4.0, one_byte=False):
    raw = socket.create_connection((host_a, port_a), timeout=timeout)
    raw.settimeout(timeout)
    line = hello_line(my_id, name, target_id=id_a)
    if one_byte:
        for i in range(len(line)):
            raw.sendall(line[i:i+1])
    else:
        raw.sendall(line)
    ctx = make_server_ssl_ctx(pem)
    tls = ctx.wrap_socket(raw, server_side=True)
    # Enviar nuestra identidad cifrada y leer la del daemon
    tls.sendall(hello_line(my_id, name))
    buf = b""
    while b"\n" not in buf:
        buf += tls.recv(4096)
    return tls

def recv_all_quiet(s, timeout=0.25):
    s.settimeout(timeout)
    try:
        return s.recv(4096)
    except socket.timeout:
        return b"TIMEOUT"
    except OSError:
        return b""

# --- 2a. Saludo TCP de a 1 byte ---
fid_1b = "onebyte00000000000000000000000000001"
fd1, fp1 = make_fake_identity(fid_1b)
try:
    s1 = connect_tls_open(fid_1b, "OneByte", fp1, one_byte=True)
    s1.close()
    ok("saludo TCP de a 1 byte aceptado correctamente")
except Exception as e:
    mal("saludo TCP de a 1 byte", str(e))
finally:
    shutil.rmtree(fd1, ignore_errors=True)

time.sleep(0.6)

# --- 2b. LI-2/LI-3: 4 conexiones sin emparejar inactivas agotan MAX_GUESTS_PER_HOST ---
conns = []
try:
    for idx in range(4):
        fid = f"fakehost000000000000000000000000000{idx+1}"
        fd, fp = make_fake_identity(fid)
        try:
            s = connect_tls_open(fid, f"Guest{idx}", fp)
            conns.append((s, fd))
        except Exception as e:
            print(f"      (guest {idx} err: {e})")
            shutil.rmtree(fd, ignore_errors=True)
        time.sleep(0.55)
    # Esperar mas que HANDSHAKE_MS (5s)
    time.sleep(5.5)
    alive = 0
    for s, _ in conns:
        res = recv_all_quiet(s, timeout=0.15)
        if res == b"TIMEOUT":
            alive += 1
    fid5 = "fakehost0000000000000000000000000005"
    fd5, fp5 = make_fake_identity(fid5)
    fifth_blocked = False
    try:
        s5 = connect_tls_open(fid5, "Guest5", fp5, timeout=1.5)
        s5.close()
    except Exception:
        fifth_blocked = True
    finally:
        shutil.rmtree(fd5, ignore_errors=True)
    if alive == 4 and fifth_blocked:
        mal("LI-2/LI-3: 4 invitados .Open inactivos no vencen y agotan cupo por host",
            f"vivas_tras_5.5s={alive}/4 quinta_bloqueada={fifth_blocked}")
    else:
        ok(f"LI-2/LI-3: conexiones sin emparejar (vivas={alive}, quinta_bloqueada={fifth_blocked})")
finally:
    for s, fd in conns:
        try: s.close()
        except Exception: pass
        shutil.rmtree(fd, ignore_errors=True)

time.sleep(0.6)

# --- 2c. Cortes en cada etapa + entradas LI-1/LI-5 + FD leak ---
fds_before = count_fds(pa)
for stage in range(9):
    try:
        r = socket.create_connection((host_a, port_a), timeout=1.0)
        if stage % 3 == 0:
            r.close()
        elif stage % 3 == 1:
            r.sendall(b'{"type":"kdeconnect.ident')
            r.close()
        else:
            r.sendall(hello_line("cut000000000000000000000000000000001", "Cut", target_id=id_a))
            r.sendall(b"\x16\x03\x01\x00\x05hello")
            r.close()
    except Exception:
        pass
    time.sleep(0.05)

# LI-1: identidad > 8 KiB y profundidad JSON > 16
for payload in [b"A" * 9000 + b"\n", b"{" * 20 + b"}" * 20 + b"\n"]:
    try:
        r = socket.create_connection((host_a, port_a), timeout=1.0)
        r.sendall(payload)
        _ = recv_all_quiet(r, timeout=0.2)
        r.close()
    except Exception:
        pass
    time.sleep(0.55)

time.sleep(0.3)
fds_after = count_fds(pa)
if fds_after <= fds_before + 2:
    ok(f"sin fuga de FDs tras cortes y entradas invalidas ({fds_before} -> {fds_after})")
else:
    mal("posible fuga de FDs tras cortes y entradas invalidas", f"{fds_before} -> {fds_after}")

# --- 2d. Epoll spin en reposo ---
c0 = cpu_ticks(pa)
time.sleep(0.5)
c1 = cpu_ticks(pa)
if c1 - c0 <= 5:
    ok(f"sin epoll spin en reposo (delta={c1-c0} ticks/0.5s)")
else:
    mal("posible epoll spin en reposo", f"delta={c1-c0} ticks/0.5s")

# --- 2e. IPC MAX_CLIENTS=16 ---
ipc_socks = []
closed_extra = 0
try:
    for n in range(18):
        s = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        s.settimeout(1.0)
        try:
            s.connect(sock_a)
            s.sendall(b'{"do":"watch"}\n')
            ipc_socks.append(s)
        except BrokenPipeError:
            # Cortada antes de llegar a escribir: también es un rechazo, si es de las que sobran.
            closed_extra += n >= 16
            s.close()
        except Exception:
            s.close()
        time.sleep(0.02)
    for s in ipc_socks[16:]:
        res = recv_all_quiet(s, timeout=0.3)
        if res == b"":
            closed_extra += 1
    if len(ipc_socks) >= 16 and closed_extra == 2:
        ok(f"IPC MAX_CLIENTS=16 respetado (cerrados extra={closed_extra}/2)")
    else:
        mal("IPC MAX_CLIENTS=16", f"conectados={len(ipc_socks)} cerrados_extra={closed_extra}")
finally:
    for s in ipc_socks:
        try: s.close()
        except Exception: pass

time.sleep(0.3)

# --- 2f. Sesion autenticada como equipo emparejado B (hostil) ---
resp = ipc_req({"do": "allow", "id": id_b, "feature": "files", "on": True})
assert resp and resp.get("ok"), f"allow files failed: {resp}"
pem_b = os.path.join(state_b, "identity.pem")
ctrl_tls = connect_tls_open(id_b, "Dos", pem_b)
time.sleep(0.2)

def watch_events():
    s = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
    s.settimeout(3.0)
    s.connect(sock_a)
    s.sendall(b'{"do":"watch"}\n')
    return s

def next_transfer_end(ws, timeout=3.0):
    ws.settimeout(timeout)
    buf = b""
    deadline = time.time() + timeout
    while time.time() < deadline:
        try:
            c = ws.recv(65536)
        except socket.timeout:
            break
        if not c:
            break
        buf += c
        while b"\n" in buf:
            line, buf = buf.split(b"\n", 1)
            try:
                ev = json.loads(line.decode())
            except Exception:
                continue
            if ev.get("event") == "transfer" and ev.get("state") in ("done", "failed"):
                return ev
    return None

def send_file_hostile(filename, payload_size, folder=None, use_sum=False, data_chunks=None,
                      send_sha_override=None, close_abrupt=False, listen_port=1750,
                      send_extra_after_sum=b""):
    srv = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    srv.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    srv.bind(("0.0.0.0", listen_port))
    srv.listen(1)
    srv.settimeout(2.5)

    body = {"filename": filename}
    if folder is not None:
        body["aesyFolder"] = folder
    if use_sum:
        body["aesySum"] = True
    pkt = {"id": int(time.time()*1000), "type": "kdeconnect.share.request", "body": body}
    if payload_size is not None:
        pkt["payloadSize"] = payload_size
        pkt["payloadTransferInfo"] = {"port": listen_port}

    ctrl_tls.sendall((json.dumps(pkt) + "\n").encode())
    if payload_size is None or payload_size == 0:
        srv.close()
        return "sent_empty"

    try:
        conn, _ = srv.accept()
    except socket.timeout:
        srv.close()
        return "no_connect"
    srv.close()

    try:
        sctx = make_server_ssl_ctx(pem_b)
        dtls = sctx.wrap_socket(conn, server_side=True)
        h = hashlib.sha256()
        for ch in (data_chunks or []):
            dtls.sendall(ch)
            h.update(ch)
        if use_sum:
            digest = send_sha_override if send_sha_override is not None else h.digest()
            dtls.sendall(digest + send_extra_after_sum)
        if close_abrupt:
            dtls.setsockopt(socket.SOL_SOCKET, socket.SO_LINGER, b"\x01\x00\x00\x00\x00\x00\x00\x00")
            dtls.close()
        else:
            try:
                dtls.unwrap()
            except Exception:
                pass
            dtls.close()
        return "sent"
    except Exception as e:
        return f"err:{e}"

ws = watch_events()

# Test 1: PE-2 / Action.Blocked (solo una vez por funcion y conexion)
ipc_req({"do": "allow", "id": id_b, "feature": "ping", "on": False})
def read_blocked(ws, timeout=0.6):
    ws.settimeout(timeout)
    buf = b""
    events = []
    end = time.time() + timeout
    while time.time() < end:
        try:
            c = ws.recv(65536)
            if not c:
                break
            buf += c
            while b"\n" in buf:
                line, buf = buf.split(b"\n", 1)
                ev = json.loads(line.decode())
                if ev.get("event") == "blocked":
                    events.append(ev)
        except socket.timeout:
            break
    return events

ctrl_tls.sendall((json.dumps({"id": 1, "type": "kdeconnect.ping", "body": {"message": "uno"}}) + "\n").encode())
ctrl_tls.sendall((json.dumps({"id": 2, "type": "kdeconnect.ping", "body": {"message": "dos"}}) + "\n").encode())
blks = read_blocked(ws)
if len(blks) == 1 and blks[0].get("feature") == "ping":
    ok("PE-2 / Action.Blocked: emitido una sola vez por funcion y conexion")
else:
    mal("PE-2 / Action.Blocked", f"eventos={blks}")
ipc_req({"do": "allow", "id": id_b, "feature": "ping", "on": True})

# Test 2: AR-3 payloadSize enorme (1 TiB)
res = send_file_hostile("gigante.bin", 1099511627776, data_chunks=[], listen_port=1750)
ev = next_transfer_end(ws, timeout=2.0)
if res == "sent":
    mal("AR-3: payloadSize de 1 TiB aceptado sin tope de tamaño declarado", f"res={res} ev={ev}")
else:
    ok(f"AR-3: payloadSize de 1 TiB rechazado ({res})")

# Test 3: AR-1 aesyFolder no-string (123)
before_files = set(os.listdir(dl_a))
res = send_file_hostile("nonstr.txt", 4, folder=123, data_chunks=[b"hola"], listen_port=1751)
ev = next_transfer_end(ws, timeout=2.0)
after_files = set(os.listdir(dl_a))
if "nonstr.txt" in (after_files - before_files):
    mal("AR-1: aesyFolder no-string (123) aceptado silenciosamente como carpeta vacia", f"ev={ev}")
else:
    ok(f"AR-1: aesyFolder no-string rechazado (ev={ev})")

# Test 4: AR-1 aesyFolder traversal (../escape)
res = send_file_hostile("escape.txt", 4, folder="../escape", data_chunks=[b"hola"], listen_port=1752)
if res == "no_connect":
    ok("AR-1: aesyFolder '../escape' rechazado sin abrir conexion")
else:
    mal("AR-1: aesyFolder '../escape'", f"res={res}")

# Test 5: AR-1 aesyFolder con barra invertida
res = send_file_hostile("bs.txt", 4, folder="a\\b", data_chunks=[b"hola"], listen_port=1753)
if res == "no_connect":
    ok("AR-1: aesyFolder con barra invertida rechazado")
else:
    mal("AR-1: aesyFolder con barra invertida", f"res={res}")

# Test 6: AR-3 / aesySum checksum malo
res = send_file_hostile("badsum.txt", 4, use_sum=True, data_chunks=[b"hola"],
                        send_sha_override=b"\x00"*32, listen_port=1754)
ev = next_transfer_end(ws, timeout=2.0)
if ev and ev.get("state") == "failed" and ev.get("why") == "integrity" and not os.path.exists(os.path.join(dl_a, "badsum.txt")):
    ok("AR-3 / aesySum: checksum invalido rechazado sin dejar archivo")
else:
    mal("AR-3 / aesySum: checksum invalido", f"res={res} ev={ev}")

# Test 7: AR-3 / aesySum byte extra tras SHA-256
res = send_file_hostile("extra.txt", 4, use_sum=True, data_chunks=[b"hola"],
                        send_extra_after_sum=b"X", listen_port=1755)
ev = next_transfer_end(ws, timeout=2.0)
if ev and ev.get("state") == "failed" and ev.get("why") == "integrity" and not os.path.exists(os.path.join(dl_a, "extra.txt")):
    ok("AR-3 / aesySum: byte extra tras SHA-256 rechazado")
else:
    mal("AR-3 / aesySum: byte extra", f"res={res} ev={ev}")

# Test 8: AR-3 transferencia truncada
res = send_file_hostile("short.txt", 10, use_sum=False, data_chunks=[b"hola"], listen_port=1756)
ev = next_transfer_end(ws, timeout=2.0)
if ev and ev.get("state") == "failed" and not os.path.exists(os.path.join(dl_a, "short.txt")):
    ok("AR-3: transferencia truncada rechazada sin dejar archivo")
else:
    mal("AR-3: transferencia truncada", f"res={res} ev={ev}")

# Test 9: AR-3 / aesySum recibido de a 1 byte
res = send_file_hostile("byte1.txt", 5, use_sum=True, data_chunks=[b"h", b"e", b"l", b"l", b"o"], listen_port=1757)
ev = next_transfer_end(ws, timeout=2.0)
if ev and ev.get("state") == "done" and open(os.path.join(dl_a, "byte1.txt"), "rb").read() == b"hello":
    ok("AR-3 / aesySum: archivo recibido de a 1 byte OK")
else:
    mal("AR-3 / aesySum: archivo de a 1 byte", f"res={res} ev={ev}")

# Test 10: AR-2 carpeta de descargas no escribible (0555)
# Nota: dentro de `unshare --user --keep-caps` el proceso conserva CAP_DAC_OVERRIDE,
# por lo que chmod 0555 no impide escribir en el kernel de esta prueba.
print("OMITE AR-2: carpeta de descargas 0555 (CAP_DAC_OVERRIDE activo en pruebas/red.sh)")

# Test 11: AR-2 un enlace dentro de Descargas no se atraviesa. Que Descargas misma sea un enlace lo decide la
# persona (es común tenerla en otro disco) y ningún equipo puede cambiarlo: ver docs/DECISIONES.md.
real_dl = dl_a + "_real"
outside_dl = os.path.join(tmp, "afuera_dl")
os.makedirs(outside_dl, exist_ok=True)
os.symlink(outside_dl, os.path.join(dl_a, "trampa"))
for folder in ("trampa", "trampa/sub"):
    res = send_file_hostile("por_enlace.txt", 4, folder=folder, data_chunks=[b"hola"], listen_port=1759)
    ev = next_transfer_end(ws, timeout=1.0)
    if res == "no_connect" and not os.listdir(outside_dl):
        ok(f"AR-2: el enlace '{folder}' dentro de Descargas no se atraviesa")
    else:
        mal(f"AR-2: el enlace '{folder}' dentro de Descargas", f"res={res} ev={ev} afuera={os.listdir(outside_dl)}")
os.unlink(os.path.join(dl_a, "trampa"))
os.rename(dl_a, real_dl)
os.symlink(outside_dl, dl_a)
try:
    res = send_file_hostile("elegida.txt", 4, data_chunks=[b"hola"], listen_port=1760)
    next_transfer_end(ws, timeout=2.0)
    if os.path.exists(os.path.join(outside_dl, "elegida.txt")):
        ok("Descargas puede ser un enlace que puso la persona")
    else:
        mal("Descargas como enlace de la persona", f"res={res}")
finally:
    os.unlink(dl_a)
    os.rename(real_dl, dl_a)

ws.close()
ctrl_tls.close()
sys.exit(fallas_py)
PYEOF
fallas=$((fallas + rc_py))
if [[ $rc_py != 0 ]]; then echo "--- a.log ---"; tail -n 30 "$tmp/a.log"; echo "--- end a.log ---"; fi

# --- Caso 3: Reconectar B real y probar 26 puertos ocupados ---
kill "$pb" 2>/dev/null || true
wait "$pb" 2>/dev/null || true
prender_b
hasta 300 ve a Dos conectado || { mal "no se reconecto b"; exit 1; }
a allow Dos files on >/dev/null
b allow Uno files on >/dev/null

python3 - <<'PYEOF' &
import socket, time
socks = []
for p in range(1739, 1765):
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        s.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
        s.bind(("0.0.0.0", p))
        s.listen(1)
        socks.append(s)
    except OSError:
        pass
time.sleep(5)
PYEOF
pocc=$!
sleep 0.2
printf "hola" > "$tmp/test_busy.txt"
if a send Dos "$tmp/test_busy.txt" >"$tmp/busy.out" 2>&1; then
    mal "26 puertos ocupados: send devolvio 0"
else
    if grep -qi "demasiadas transferencias" "$tmp/busy.out" && ve a Dos conectado; then
        ok "26 puertos ocupados (1739..1764): falla limpio con busy y daemon sigue vivo"
    else
        mal "26 puertos ocupados (1739..1764)" "$(cat "$tmp/busy.out")"
    fi
fi
kill "$pocc" 2>/dev/null || true
wait "$pocc" 2>/dev/null || true

# --- Caso 4: CLI - ruta relativa con PWD desactualizado ---
mkdir -p "$tmp/cwd_real" "$tmp/cwd_fake"
printf "real" > "$tmp/cwd_real/rel.txt"
if (cd "$tmp/cwd_real" && PWD="$tmp/cwd_fake" XDG_RUNTIME_DIR=$tmp/a aesy send Dos rel.txt >"$tmp/rel.out" 2>&1); then
    ok "CLI: ruta relativa con PWD desactualizado"
else
    mal "CLI: ruta relativa usa variable PWD en lugar de getcwd()" "$(cat "$tmp/rel.out")"
fi

# --- Caso 5: CLI - dos `aesy send` simultaneos al mismo equipo ---
head -c 20971520 /dev/zero > "$tmp/big1.bin"
printf "peq" > "$tmp/small2.bin"
XDG_RUNTIME_DIR=$tmp/a aesy send Dos "$tmp/big1.bin" >"$tmp/s1.out" 2>&1 &
ps1=$!
sleep 0.05
XDG_RUNTIME_DIR=$tmp/a aesy send Dos "$tmp/small2.bin" >"$tmp/s2.out" 2>&1 &
ps2=$!
wait "$ps1"; rc1=$?
wait "$ps2"; rc2=$?
if grep -q "small2.bin" "$tmp/s1.out" || grep -q "big1.bin" "$tmp/s2.out"; then
    mal "CLI: dos 'aesy send' simultaneos mezclan sus eventos de progreso y estado" \
        "s1_vio_small2=$(grep -c small2.bin "$tmp/s1.out") s2_vio_big1=$(grep -c big1.bin "$tmp/s2.out")"
else
    ok "CLI: dos 'aesy send' simultaneos aislados"
fi

# --- Caso 6: RE-1 verificar que logs no contengan nombres de archivo ni contenido ---
if grep -qE "nonstr\.txt|badsum\.txt|extra\.txt|short\.txt|byte1\.txt|gigante\.bin|escape\.txt|big1\.bin|small2\.bin" "$tmp/a.log" "$tmp/b.log"; then
    mal "RE-1: log contiene nombre de archivo"
else
    ok "RE-1: logs no contienen nombres de archivo ni contenido"
fi

# --- Caso 7: Ambos daemons siguen vivos al final ---
if ve a Dos conectado; then
    ok "ambos daemons siguen vivos al final"
else
    mal "algun daemon murio o se desconecto al final"
fi

exit "$fallas"
