#!/usr/bin/env bash
# Contra el KDE Connect oficial instalado, en una red y una carpeta personal de mentira: pruebas/red.sh pruebas/oficial.sh
command -v kdeconnectd >/dev/null || { echo "falta KDE Connect"; exit 1; }
k=$tmp/k; mkdir -m 700 "$tmp/a" "$k" "$k/run"; mkdir -p "$k/Downloads" "$tmp/bajadas"; mkfifo "$k/ordenes"; exec 9<>"$k/ordenes"
fallas=0
a() { XDG_RUNTIME_DIR=$tmp/a aesy "$@"; }
hasta() { local n=$1; shift; for _ in $(seq "$n"); do if "$@" >/dev/null 2>&1; then return 0; fi; sleep 0.05; done; return 1; }
prueba() { local que=$1; shift; if "$@"; then echo "OK    $que"; else echo "FALLA $que"; fallas=$((fallas + 1)); fi; }
# Las órdenes corren adentro de la sesión de KDE, una por vez; `$id` es Aesy visto desde ahí.
en_k() { echo "$*" >&9; }
llega() { hasta 60 rg -q "$1" "$tmp/a.eventos"; }

XDG_RUNTIME_DIR=$tmp/a AESY_STATE=$tmp/a/s AESY_NAME=Aesy AESY_DOWNLOADS=$tmp/bajadas aesyd 2>"$tmp/a.log" &
cat > "$tmp/k.sh" <<'K'
dbus-monitor "interface='org.freedesktop.Notifications',member='Notify'" >$HOME/avisos 2>&1 &
kdeconnectd >$HOME/kde.log 2>&1 &
propiedad() { busctl --user get-property org.kde.kdeconnect "/modules/kdeconnect/devices/$id/$1" "org.kde.kdeconnect.device.$1" "$2"; }
while read -r orden; do eval "$orden"; done < $HOME/ordenes
K
en_b env -u WAYLAND_DISPLAY -u DISPLAY HOME="$k" XDG_CONFIG_HOME="$k/c" XDG_DATA_HOME="$k/d" XDG_CACHE_HOME="$k/x" XDG_RUNTIME_DIR="$k/run" \
    QT_QPA_PLATFORM=offscreen QT_FORCE_STDERR_LOGGING=1 QT_LOGGING_RULES='kdeconnect*.debug=true' timeout 60 dbus-run-session -- bash "$tmp/k.sh" >"$k/salida" 2>&1 &
trap 'pkill -P $$ 2>/dev/null || true; kill $(jobs -p) 2>/dev/null || true; wait 2>/dev/null || true; rm -rf -- "$tmp"' EXIT

hasta 200 rg -q "Daemon start completed" "$k/kde.log" || { bat -pp "$k/salida" "$k/kde.log"; exit 1; }
a connect 10.77.0.2 >/dev/null
ve_a() { a devices | rg -q "$1"; }
prueba "se ven" hasta 100 ve_a 'sin emparejar'
kde=$(a devices | rg -o '"([^"]+)"' -r '$1' | head -1)
en_k 'for _ in $(seq 40); do id=$(kdeconnect-cli -l --id-only 2>/dev/null | head -1); [[ $id ]] && break; sleep 0.1; done; kdeconnect-cli -d $id --pair'
prueba "KDE pide emparejar y hay código" hasta 100 ve_a código
a watch > "$tmp/a.eventos" &
codigo=$(a devices | rg -o 'código (\w+)' -r '$1')
en_k 'busctl --user get-property org.kde.kdeconnect /modules/kdeconnect/devices/$id org.kde.kdeconnect.device verificationKey > $HOME/codigo'
prueba "KDE muestra el mismo código ($codigo)" hasta 40 rg -qi "\"$codigo\"" "$k/codigo"
a confirm "$kde" "$codigo" >/dev/null
prueba "emparejados" hasta 100 ve_a '  conectado'
for f in files clipboard input; do a allow "$kde" $f on >/dev/null; done
sleep 0.5; head -c 3000000 /dev/urandom > "$tmp/ida.bin"; head -c 3000000 /dev/urandom > "$k/vuelta.bin"

a ping "$kde" "hola desde Blood" >/dev/null; a text "$kde" "https://example.org" >/dev/null || true
prueba "ping a KDE" hasta 60 rg -q "hola desde Blood" "$k/avisos"
a send "$kde" "$tmp/ida.bin" >/dev/null
prueba "archivo a KDE" hasta 60 cmp -s "$tmp/ida.bin" "$k/Downloads/ida.bin"
en_k 'propiedad battery charge > $HOME/bateria'
real=$(bat -pp /sys/class/power_supply/BAT*/capacity 2>/dev/null | head -1)
[[ -z $real ]] || prueba "KDE ve la batería de la PC ($real %)" hasta 60 rg -q "i $real" "$k/bateria"
en_k 'kdeconnect-cli -d $id --ping-msg "hola desde KDE"'; prueba "ping de KDE" llega 'hola desde KDE'
en_k 'kdeconnect-cli -d $id --share-text "texto de KDE"'; prueba "texto de KDE" llega 'texto de KDE'
en_k 'kdeconnect-cli -d $id --share https://example.org/x'; prueba "enlace de KDE" llega 'example.org/x'
en_k 'kdeconnect-cli -d $id --ring'; prueba "KDE hace sonar la PC" llega 'findmyphone.request'
en_k 'kdeconnect-cli -d $id --share $HOME/vuelta.bin'; prueba "archivo de KDE" hasta 80 cmp -s "$k/vuelta.bin" "$tmp/bajadas/vuelta.bin"
en_k 'kdeconnect-cli -d $id --unpair'; prueba "KDE desempareja y Aesy lo olvida" hasta 60 ve_a 'sin emparejar'
[[ $fallas == 0 ]] || { echo "--- Aesy"; bat -pp "$tmp/a.log" "$tmp/a.eventos" | tail -30; echo "--- KDE"; tail -60 "$k/kde.log"; tail -5 "$k/salida"; }
exit "$fallas"
