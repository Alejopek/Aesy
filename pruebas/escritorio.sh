#!/usr/bin/env bash
# El daemon contra un escritorio falso, de punta a punta: pruebas/red.sh pruebas/escritorio.sh
# "Uno" es la PC y "Dos" hace de teléfono. Los casos están en pruebas/escritorio/casos.py.
gen=$raiz/native/wayland/generated
export PATH="$HOME/.blood/toolchains/v0.0.26:$PATH" BLOOD_CC=${BLOOD_CC:-/usr/lib/llvm22/bin/clang}
"$BLOOD_CC" -std=c23 -Wall -Wextra -Werror -O2 -I"$gen" "$gen"/{ext-data-control-v1,virtual-keyboard-unstable-v1,wlr-virtual-pointer-unstable-v1}.c \
    "$raiz/pruebas/escritorio/compositor.c" -lwayland-server -lxkbcommon -lm -o "$tmp/compositor" & c=$!
blood build "$raiz/pruebas/escritorio/bus" -o "$tmp/falsos" >"$tmp/falsos.log" 2>&1 || { bat -pp "$tmp/falsos.log"; exit 1; }
wait $c

mkdir -p "$tmp/energia/BAT0" "$tmp/nada"
mkdir -p "$tmp/estado/caelestia"
echo Battery > "$tmp/energia/BAT0/type"; echo 80 > "$tmp/energia/BAT0/capacity"; echo Discharging > "$tmp/energia/BAT0/status"
entorno_a=(LANG=es_AR.UTF-8 LC_ALL= XDG_STATE_HOME="$tmp/estado" XDG_CONFIG_HOME="$tmp/config" AESY_POWER="$tmp/energia" DBUS_SESSION_BUS_ADDRESS="unix:path=$tmp/a/bus" WAYLAND_DISPLAY=wayland-0)
entorno_b=(LANG=en_US.UTF-8 LC_ALL= AESY_POWER="$tmp/nada" WAYLAND_DISPLAY=wayland-0
    AESY_ACCEPTS=kdeconnect.mousepad.echo,kdeconnect.systemvolume,kdeconnect.notification.request,kdeconnect.notification.reply,kdeconnect.notification.action,aesy.theme)
source "$raiz/pruebas/dos.sh"
python3 "$raiz/pruebas/escritorio/casos.py" "$tmp" || fallas=$((fallas + 1))
[[ $fallas == 0 ]] || bat -pp "$tmp/a.log" "$tmp/b.log"
exit "$fallas"
