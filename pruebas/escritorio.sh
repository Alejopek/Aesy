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
    AESY_ACCEPTS=kdeconnect.mousepad.echo,kdeconnect.systemvolume,kdeconnect.notification.request,kdeconnect.notification.reply,kdeconnect.notification.action,aesy.theme,aesy.turn.request,aesy.clips)
source "$raiz/pruebas/dos.sh"
python3 "$raiz/pruebas/escritorio/casos.py" "$tmp" || fallas=$((fallas + 1))
# Como un teléfono que pierde el Wi-Fi y vuelve antes de que la PC lo note: su conexión muere y nadie avisa.
# Al emparejar pudieron llamarse los dos a la vez: ese reemplazo no cuenta.
antes=$(rg -c 'Why.Replaced' "$tmp/a.log" || true)
en_b ip link set vb down; en_b ss -K dst 10.77.0.1 >/dev/null; en_b ip link set vb up; en_b ip route replace default dev vb
hasta 600 bash -c "(( \$(rg -c 'Why.Replaced' $tmp/a.log) > ${antes:-0} ))" || mal "la conexión no se reemplazó: la prueba no prueba nada"
bateria_en_b() { rg -q '"currentCharge":45' <(timeout 0.3 env XDG_RUNTIME_DIR="$tmp/b" aesy watch); }
prueba "quien vuelve sin que se note recibe todo de nuevo" hasta 10 bateria_en_b
[[ $fallas == 0 ]] || bat -pp "$tmp/a.log" "$tmp/b.log"
exit "$fallas"
