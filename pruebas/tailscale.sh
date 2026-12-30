#!/usr/bin/env bash
# Dos Aesy en redes donde el anuncio general no llega, y un `tailscaled` falso: pruebas/red.sh pruebas/tailscale.sh
export AESY_TAILSCALE=$tmp/tailscaled.sock
python3 -I -c '
import json, os, socket, sys
tmp = sys.argv[1]
s = socket.socket(socket.AF_UNIX); s.bind(f"{tmp}/tailscaled.sock"); s.listen()
while True:
    c, _ = s.accept()
    pedido = c.recv(4096).decode()
    with open(f"{tmp}/pedidos", "a") as f: f.write(pedido)
    par = {"HostName": "Dos", "OS": "android", "UserID": 7, "Online": True, "TailscaleIPs": ["10.77.0.2"]}
    estado = {"BackendState": "Running" if os.path.exists(f"{tmp}/encendido") else "Stopped", "Self": {"UserID": 7}, "Peer": {"nodekey:a": par}}
    c.sendall(b"HTTP/1.0 200 OK\r\n\r\n" + json.dumps(estado).encode()); c.close()
' "$tmp" & 
ip route del default dev va; en_b ip route del default dev vb
fallas=0
prueba() { local que=$1; shift; if "$@"; then echo "OK    $que"; else echo "FALLA $que"; fallas=$((fallas + 1)); fi; }
hasta() { local n=$1; shift; for _ in $(seq "$n"); do if "$@" >/dev/null 2>&1; then return 0; fi; sleep 0.05; done; return 1; }
mkdir -m 700 "$tmp/a" "$tmp/b"
prender() { env XDG_RUNTIME_DIR="$tmp/$1" AESY_STATE="$tmp/$1/s" AESY_NAME="$2" AESY_DOWNLOADS="$tmp/$1/bajadas" aesyd 2>>"$tmp/$1.log" & }
prender a Uno
( unset AESY_TAILSCALE; export XDG_RUNTIME_DIR=$tmp/b AESY_STATE=$tmp/b/s AESY_NAME=Dos AESY_DOWNLOADS=$tmp/b/bajadas AESY_TAILSCALE=$tmp/nada; exec nsenter --net="/proc/$otra/ns/net" --preserve-credentials -- aesyd ) 2>>"$tmp/b.log" &
a() { XDG_RUNTIME_DIR=$tmp/a aesy "$@"; }
hasta 100 a devices
# Alguien tiene que estar mirando para que valga la pena preguntar.
a watch > "$tmp/novedades" &
hasta 100 rg -q local-tailscaled.sock "$tmp/pedidos"
prueba "solo pregunta el estado" bash -c "[[ \$(rg -c '^GET /localapi/v0/status HTTP/1.0' $tmp/pedidos) == \$(rg -c '^(GET|POST|PUT|PATCH|DELETE)' $tmp/pedidos) ]]"
sleep 1
prueba "con Tailscale apagado no aparece nadie" bash -c "! XDG_RUNTIME_DIR=$tmp/a aesy devices | rg -q Dos"
touch "$tmp/encendido"
prueba "al encenderse, el otro equipo aparece sin escribir su dirección" hasta 300 bash -c "XDG_RUNTIME_DIR=$tmp/a aesy devices | rg -q Dos"
prueba "la ventana se entera de quién está en la red de Tailscale" rg -q '"event":"tailnet","on":true,"peers":\[\{"name":"Dos","kind":"phone","ip":"10.77.0.2","online":true' "$tmp/novedades"
[[ $fallas == 0 ]] || bat -pp "$tmp/a.log" "$tmp/b.log" "$tmp/novedades"
exit "$fallas"
