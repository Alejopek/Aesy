#!/usr/bin/env bash
# LO-2: otra persona con cuenta en la misma PC. Necesita UIDs delegados en /etc/subuid, sin root.
set -euo pipefail
raiz=$(cd -- "$(dirname -- "$0")/.." && pwd)
if [[ ${AESY_OTRO:-} != 1 ]]; then
    export AESY_OTRO=1
    unset DBUS_SESSION_BUS_ADDRESS WAYLAND_DISPLAY WAYLAND_SOCKET PULSE_SERVER DISPLAY
    exec unshare --user --map-current-user --map-auto --keep-caps --net --mount --pid --fork --kill-child --mount-proc -- "$raiz/pruebas/otro-usuario.sh"
fi
tmp=$(mktemp -d); trap 'kill $(jobs -p) 2>/dev/null || true; wait 2>/dev/null || true; rm -rf -- "$tmp"' EXIT
fallas=0
prueba() { local que=$1; shift; if "$@"; then echo "OK    $que"; else echo "FALLA $que"; fallas=$((fallas + 1)); fi; }
no() { ! "$@"; }
# El binario se copia: la carpeta personal de quien prueba puede no dejar pasar a otros.
mkdir "$tmp/bin" "$tmp/run" "$tmp/s"; cp "$raiz/build/aesy" "$raiz/build/aesyd" "$tmp/bin/"
chmod 755 "$tmp" "$tmp/bin"; chmod 700 "$tmp/run" "$tmp/s"
export XDG_RUNTIME_DIR=$tmp/run AESY_STATE=$tmp/s PATH="$tmp/bin:$PATH"
ip link set lo up
AESY_NAME=Uno aesyd 2>"$tmp/log" &
yo() { timeout 5 aesy devices >"$tmp/yo" 2>&1; }
otro() { setpriv --reuid=1 --regid=1 --clear-groups --inh-caps=-all --bounding-set=-all timeout 5 "$@" >"$tmp/otro" 2>&1; }
for _ in $(seq 300); do yo && break; sleep 0.01; done
prueba "su dueño le habla" yo
prueba "es de verdad otro usuario" bash -c "[[ $(setpriv --reuid=1 --regid=1 --clear-groups id -u) == 1 && $(id -u) != 1 ]]"
prueba "LO-2: otro usuario no llega al socket" no otro aesy devices
socket=$(fd -HI -t s . "$tmp/run"); prueba "LO-2: el socket es 0600" test "$(stat -c %a "$socket")" = 600
prueba "LO-1: no lee la identidad ni la lista de equipos" no otro rg -uuu . "$tmp/s"
# Aunque alguien afloje los permisos a mano, el daemon mira quién se conecta.
fd -HI . "$tmp/run" -x chmod a+rwX; chmod 755 "$tmp/run"
prueba "con el socket abierto a todos, conecta" otro python3 -I -c "import socket,sys; socket.socket(socket.AF_UNIX).connect(sys.argv[1])" "$socket"
prueba "LO-2: y aun así el daemon no le contesta" no otro aesy devices
prueba "su dueño le sigue hablando" yo
[[ $fallas == 0 ]] || bat -pp "$tmp/log" "$tmp/otro"
exit "$fallas"
