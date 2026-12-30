#!/usr/bin/env bash
# Dos redes aisladas del resto, unidas por un cable virtual. Sin root y sin tocar la red real.
#   pruebas/red.sh GUION [ARGUMENTOS]   corre GUION dentro de la primera red, con `en_b ORDEN` para la segunda.
set -euo pipefail
raiz=$(cd -- "$(dirname -- "$0")/.." && pwd)
if [[ ${AESY_RED:-} != 1 ]]; then
    export AESY_RED=1
    # Los sockets con nombre atraviesan la red aislada: nada de esto toca el escritorio de quien prueba.
    unset DBUS_SESSION_BUS_ADDRESS WAYLAND_DISPLAY WAYLAND_SOCKET PULSE_SERVER DISPLAY
    exec unshare --user --map-current-user --keep-caps --net --mount --pid --fork --kill-child --mount-proc \
        -- "$raiz/pruebas/red.sh" "$@"
fi
# La línea de comandos habla el idioma del sistema, y las pruebas leen lo que dice.
export LC_ALL= LANG=es_AR.UTF-8
tmp=$(mktemp -d)
trap 'kill $(jobs -p) 2>/dev/null || true; wait 2>/dev/null || true; rm -rf -- "$tmp"' EXIT
unshare --net sleep infinity & otra=$!
# Las comillas de la derecha importan: sin ellas `net:[402…]` es un patrón y nunca es igual a sí mismo.
while [[ $(readlink /proc/$otra/ns/net) == "$(readlink /proc/self/ns/net)" ]]; do sleep 0.01; done
en_b() { nsenter --net=/proc/$otra/ns/net --preserve-credentials -- "$@"; }
ip link add name va type veth peer name vb netns "$otra"
ip addr add 10.77.0.1/24 broadcast 10.77.0.255 dev va
ip link set lo up; ip link set va up
ip route add default dev va
en_b ip addr add 10.77.0.2/24 broadcast 10.77.0.255 dev vb
en_b ip link set lo up; en_b ip link set vb up
en_b ip route add default dev vb
export PATH="$raiz/build:$PATH"
guion=$1; shift
source "$guion"
