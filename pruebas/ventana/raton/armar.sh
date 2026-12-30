#!/usr/bin/env bash
set -euo pipefail

if [[ $# != 1 || -z $1 ]]; then
    echo "uso: armar.sh DESTINO" >&2
    exit 2
fi

root=$(cd -- "$(dirname -- "$0")" && pwd)
destino=$1
xdg_xml=/usr/share/wayland-protocols/stable/xdg-shell/xdg-shell.xml
wlr_xml="$root/protocols/wlr-virtual-pointer-unstable-v1.xml"

command -v wayland-scanner >/dev/null
[[ -r $xdg_xml ]]
[[ -r $wlr_xml ]]
mkdir -p -- "$destino"
wayland-scanner client-header "$wlr_xml" "$destino/wlr-virtual-pointer-unstable-v1-client-protocol.h"
wayland-scanner private-code "$wlr_xml" "$destino/wlr-virtual-pointer-unstable-v1-protocol.c"
wayland-scanner client-header "$xdg_xml" "$destino/xdg-shell-client-protocol.h"
wayland-scanner private-code "$xdg_xml" "$destino/xdg-shell-protocol.c"
flags=(-std=c23 -Wall -Wextra -Werror -O2 -g -I"$destino")
/usr/lib/llvm22/bin/clang "${flags[@]}" "$root/raton.c" \
    "$destino/wlr-virtual-pointer-unstable-v1-protocol.c" -lwayland-client -o "$destino/raton"
/usr/lib/llvm22/bin/clang "${flags[@]}" "$root/arrastre.c" "$destino/xdg-shell-protocol.c" \
    -lwayland-client -o "$destino/arrastre"

for binario in raton arrastre; do
    salida="$destino/rechazo-$binario.txt"
    if env -u WAYLAND_SOCKET WAYLAND_DISPLAY=wayland-1 XDG_RUNTIME_DIR=/run/user/1000 \
        "$destino/$binario" salida file:///tmp/prueba </dev/null >"$salida" 2>&1; then
        echo "$binario aceptó la sesión real" >&2
        exit 1
    fi
    if ! rg -q '^sesión Wayland de prueba rechazada$' "$salida"; then
        cat "$salida" >&2
        echo "$binario rechazó después de intentar conectarse" >&2
        exit 1
    fi
    rm -f -- "$salida"
done

echo "OK raton y arrastre compilan; ambos rechazan la sesión real antes de conectar"
