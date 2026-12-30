#!/usr/bin/env bash
# LO-3: el daemon arranca con las restricciones de `daemon/aesy.service`, en una unidad temporal, sin red y sin
# tocar el escritorio ni el estado de quien prueba.
set -euo pipefail
raiz=$(cd -- "$(dirname -- "$0")/.." && pwd)
dir=$(mktemp -d -p "$HOME/.cache" aesy-prueba.XXXX)
trap 'systemctl --user stop aesy-prueba 2>/dev/null || true; rm -rf -- "$dir"' EXIT
cp "$raiz/build/aesyd" "$dir/aesyd"
props=()
while read -r linea; do
    [[ $linea == [A-Z]*=* && $linea != ExecStart=* && $linea != Restart* ]] && props+=(-p "$(sed "s|%h/.local/bin|$dir|; s|%h|$HOME|g; s|%t|$XDG_RUNTIME_DIR|g" <<<"$linea")")
done < <(sed -n '/^\[Service\]/,/^\[Install\]/p' "$raiz/daemon/aesy.service")
fallas=0
prueba() { local que=$1; shift; if "$@" >/dev/null 2>&1; then echo "OK    $que"; else echo "FALLA $que"; fallas=1; fi; }
systemd-run --user --quiet --collect --unit aesy-prueba "${props[@]}" -p PrivateNetwork=yes -p ReadWritePaths="$dir" \
    -p UnsetEnvironment="WAYLAND_DISPLAY DBUS_SESSION_BUS_ADDRESS" -E XDG_RUNTIME_DIR="$dir" -E AESY_STATE="$dir/s" -E AESY_DOWNLOADS="$dir/d" "$dir/aesyd"
for _ in $(seq 100); do [[ -S $dir/aesy.sock ]] && break; sleep 0.02; done
responde() { XDG_RUNTIME_DIR=$dir "$raiz/build/aesy" devices; }
prueba "arranca y responde con todo restringido" responde
pid=$(systemctl --user show -P MainPID aesy-prueba)
prueba "sin privilegios nuevos" grep -q '^NoNewPrivs:.*1' "/proc/$pid/status"
prueba "con filtro de llamadas al sistema" grep -q '^Seccomp:.*2' "/proc/$pid/status"
prueba "sin capacidades" grep -q '^CapEff:.*0000000000000000' "/proc/$pid/status"
no_corre() { ! systemd-run --user --quiet --collect --wait "${props[@]}" /usr/bin/true; }
prueba "no puede ejecutar otros programas" no_corre
# Adentro no se puede ejecutar nada, así que los archivos se prueban en una unidad igual salvo por eso.
adentro() {
    local p sin=()
    for p in "${props[@]}"; do [[ $p == *ExecPaths=* ]] && p=Nice=0; sin+=("$p"); done
    systemd-run --user --quiet --collect --wait "${sin[@]}" -p ReadWritePaths="$dir" bash -c "$1"
}
prueba "escribe en lo suyo" adentro "touch '$dir/si'"
prueba "no escribe en el resto de la carpeta personal" adentro "! touch '$HOME/.cache/aesy-no'"
prueba "ni en la configuración" adentro "! touch '$HOME/.config/aesy-no'"
if compgen -G "$HOME/.ssh/*" >/dev/null; then prueba "no ve las claves SSH" adentro "! compgen -G '$HOME/.ssh/*'"; fi
systemctl --user status aesy-prueba --no-pager -n 5 2>/dev/null | sed -n '1,12p'
exit $fallas
