#!/usr/bin/env bash
# Un equipo que está en la red y también en Tailscale, y otro emparejado que no aparece: pruebas/red.sh pruebas/dos-caminos.sh
ip addr add 10.78.0.1/24 dev va; en_b ip addr add 10.78.0.2/24 dev vb
python3 -I -c '
import json, socket, sys
s = socket.socket(socket.AF_UNIX); s.bind(sys.argv[1]); s.listen()
par = {"HostName": "Dos", "OS": "android", "UserID": 7, "Online": True, "TailscaleIPs": ["10.78.0.2"]}
while True:
    c, _ = s.accept(); c.recv(4096)
    c.sendall(b"HTTP/1.0 200 OK\r\n\r\n" + json.dumps({"BackendState": "Running", "Self": {"UserID": 7}, "Peer": {"nodekey:a": par}}).encode()); c.close()
' "$tmp/tailscaled.sock" &
entorno_a=(AESY_TAILSCALE="$tmp/tailscaled.sock"); entorno_b=(AESY_TAILSCALE="$tmp/nada")
source pruebas/dos.sh
a connect 10.77.0.2 >/dev/null
# Mientras falte alguien, la PC sigue llamando a las direcciones que conoce.
kill "$pa"; wait "$pa" || true
python3 -I -c '
import json, sys
p = sys.argv[1]; d = json.load(open(p))
l = d if isinstance(d, list) else d["devices"]
l.append({**l[0], "id": "f" * len(l[0]["id"]), "name": "Ausente"})
json.dump(d, open(p, "w"))' "$tmp/a/s/devices.json"
: > "$tmp/a.log"; prender_a
prueba "el que está se une solo" hasta 800 ve a Dos conectado
prueba "el otro sigue faltando" ve a Ausente 'sin conexión'
# Un TCP abierto no alcanza: tiene que haber terminado el saludo, y no quedar ninguno por la otra dirección.
por() { ve a Dos conectado && [[ $(ss -Htn state established | rg -o '10\.7[78]\.0\.2:' | sort -u) == "10.$1.0.2:" ]]; }
saltos() { rg -c Replaced "$tmp/a.log" || echo 0; }
# Las llamadas cruzadas se descartan los primeros 5 s de cada conexión: con dos, ya conoce las dos direcciones. En el
# primer medio minuto llama cada segundo, así que si va a saltar, salta mientras se mira.
sleep 14; antes=$(saltos); sleep 12; cambios=$(($(saltos) - antes))
echo "      cambios de conexión en 12 s: $cambios"
prueba "la conexión no salta de una dirección a la otra" test "$cambios" = 0
prueba "se queda en la red directa y no en la VPN" por 77
prueba "y sigue unido" ve a Dos conectado
en_b ip addr del 10.77.0.2/24 dev vb
prueba "si la red directa se corta, vuelve por la VPN" hasta 6000 por 78
en_b ip addr add 10.77.0.2/24 broadcast 10.77.0.255 dev vb; en_b ip route replace default dev vb
prueba "y cuando la red directa vuelve, sale de la VPN" hasta 4500 por 77
sleep 3; prueba "y se queda ahí" por 77
[[ $fallas == 0 ]] || bat -pp "$tmp/a.log"
exit "$fallas"
