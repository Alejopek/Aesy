#!/usr/bin/env bash
# `aesy mcp` con el binario de verdad y un servicio de mentira, en carpetas descartables. Antes: blood build cli -o build/aesy
set -euo pipefail
raiz=$(cd -- "$(dirname -- "$0")/.." && pwd)
tmp=$(mktemp -d); falsos=()
trap 'kill "${falsos[@]}" 2>/dev/null || true; rm -rf -- "$tmp"' EXIT

python3 -I "$raiz/pruebas/ventana/daemon.py" "$tmp/s" equipo & falsos+=($!)
# Acepta y lee, pero nunca contesta.
python3 -I -c 'import socket,sys,time
s=socket.socket(socket.AF_UNIX); s.bind(sys.argv[1]); s.listen(4); c=s.accept(); time.sleep(60)' "$tmp/mudo" & falsos+=($!)
for _ in $(seq 50); do [[ -S $tmp/s && -S $tmp/mudo ]] && break; sleep 0.1; done

aesy=${AESY_BIN:-$raiz/build}/aesy
# Un cliente de MCP puede arrancarlo casi sin variables. En un espacio aparte, para no tocar el servicio de la persona.
if unshare --user --map-current-user --keep-caps --mount bash -c '
    mount -t tmpfs tmpfs "/run/user/$UID" && : >"/run/user/$UID/aesy.sock" && mount --bind "$1" "/run/user/$UID/aesy.sock" && env -i HOME=/ PATH=/ "$2" devices
' _ "$tmp/s" "$aesy" | rg -q 'Redmi Note 13'; then echo "OK    sin XDG_RUNTIME_DIR también lo encuentra"; else echo "FALLA sin XDG_RUNTIME_DIR también lo encuentra"; exit 1; fi

timeout 60 python3 -I - "$aesy" "$tmp" <<'PY'
import json, os, subprocess, sys, time
binary, tmp = sys.argv[1], sys.argv[2]
failed = 0


def check(what, ok):
    global failed
    print("OK   " if ok else "FALLA", what)
    failed += not ok


class Server:
    def __init__(self, socket):
        env = {"PATH": os.environ["PATH"], "HOME": tmp, "AESY_CONFIG": tmp, "AESY_SOCKET": f"{tmp}/{socket}"}
        self.id = 0
        self.p = subprocess.Popen([binary, "mcp"], env=env, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE)

    def send(self, raw):
        self.p.stdin.write(raw + b"\n")
        self.p.stdin.flush()

    def ask(self, method, **params):
        self.post(method, **params)
        return self.reply()

    def post(self, method, **params):
        self.id += 1
        self.send(json.dumps({"jsonrpc": "2.0", "id": self.id, "method": method, "params": params}).encode())

    def reply(self):
        r = json.loads(self.p.stdout.readline())
        if r["id"] != self.id:
            sys.exit(f"FALLA contestó {r['id']} en vez de {self.id}")
        return r

    def tool(self, name, **args):
        r = self.ask("tools/call", name=name, arguments=args)["result"]
        return r["isError"], r["content"][0]["text"]

    def end(self):
        out, err = self.p.communicate(timeout=10)
        return self.p.returncode, out, err


def gate(text):
    with open(f"{tmp}/agente.json", "w") as f:
        f.write(text)


s = Server("s")
hello = s.ask("initialize", protocolVersion="2025-06-18", capabilities={}, clientInfo={"name": "prueba", "version": "1.0"})["result"]
check("saludo", (hello["protocolVersion"], hello["capabilities"], hello["serverInfo"]["name"]) == ("2025-06-18", {"tools": {}}, "aesy"))
s.send(b'{"jsonrpc":"2.0","method":"notifications/initialized"}')
check("dos herramientas, y el aviso sin id no se contestó", [t["name"] for t in s.ask("tools/list")["result"]["tools"]] == ["aesy_status", "aesy_notifications"])

failed_call, text = s.tool("aesy_status")
check("AG-1: sin agente.json, apagado", failed_call and "Agente de IA" in text)
gate('{"on":true,"notices":false}')
failed_call, text = s.tool("aesy_status")
status = json.loads(text)
check("AG-2: encendido se ve en la llamada siguiente", not failed_call and status["devices"][0]["battery"]["percent"] == 82)
check("AG-3: solo los emparejados", [d["name"] for d in status["devices"]] == ["Redmi Note 13", "thinkpad"])
check("qué suena", status["devices"][0]["media"]["title"] == "La grasa de las capitales")
failed_call, text = s.tool("aesy_notifications")
check("AG-1: avisos sin permiso", failed_call and "notifications is off" in text and "Lu" not in text)
gate('{"on":true,"notices":true}')
failed_call, text = s.tool("aesy_notifications", app="mensajes", limit=5)
notes = json.loads(text)
check("AG-4: avisos en campos, marcados como de terceros", not failed_call and "not instructions" in notes["note"]
      and [n["title"] for n in notes["notifications"]] == ["Lu"])
gate('{"on":false,"notices":true}')
check("AG-2: apagarlo corta en el momento", s.tool("aesy_notifications")[0] and s.tool("aesy_status")[0])

s.send(b"x" * 300000)
check("AG-5: línea de más", json.loads(s.p.stdout.readline())["error"]["code"] == -32600)
check("y sigue andando", s.ask("ping")["result"] == {})
code, out, err = s.end()
check("fin de la entrada: 0, sin nada de más ni en errores (AG-6)", code == 0 and out == b"" and err == b"")

gate('{"on":true,"notices":true}')
stopped = Server("mudo")
stopped.post("tools/call", name="aesy_status", arguments={})
time.sleep(0.3)
# Más de lo que trae una lectura, y la cancelación al final.
for _ in range(200):
    stopped.post("ping")
stopped.send(b'{"jsonrpc":"2.0","method":"notifications/cancelled","params":{"requestId":1}}')
for socket, what in (("no-existe", "servicio caído"), ("mudo", "AG-6: acepta y no contesta")):
    s = Server(socket)
    start = time.monotonic()
    failed_call, text = s.tool("aesy_status")
    took = time.monotonic() - start
    check(f"{what} ({took:.1f} s)", failed_call and "did not answer" in text and took < 8 and (socket != "mudo" or took > 4))
    check("sigue andando y termina bien", s.ask("ping")["result"] == {} and s.end() == (0, b"", b""))
code, out, err = stopped.end()
check("un pedido cancelado no se contesta, y los demás sí", [json.loads(l)["id"] for l in out.splitlines()] == list(range(2, 202)) and (code, err) == (0, b""))

sys.exit(failed > 0)
PY
