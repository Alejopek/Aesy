#!/usr/bin/env bash
# Aesy y el KDE Connect oficial, los dos en los dos equipos: pruebas/red.sh pruebas/convivir.sh
command -v kdeconnectd >/dev/null || { echo "falta KDE Connect"; exit 1; }
fallas=0
prueba() { local que=$1; shift; if "$@"; then echo "OK    $que"; else echo "FALLA $que"; fallas=$((fallas + 1)); fi; }
hasta() { local n=$1; shift; for _ in $(seq "$n"); do if "$@" >/dev/null 2>&1; then return 0; fi; sleep 0.05; done; return 1; }
trap 'pkill -P $$ 2>/dev/null || true; kill $(jobs -p) 2>/dev/null || true; wait 2>/dev/null || true; rm -rf -- "$tmp"' EXIT
kde() {
    local k=$tmp/kde-$1; shift; mkdir -p "$k/run"; chmod 700 "$k" "$k/run"
    "$@" env -u WAYLAND_DISPLAY -u DISPLAY HOME="$k" XDG_CONFIG_HOME="$k/c" XDG_DATA_HOME="$k/d" XDG_CACHE_HOME="$k/x" XDG_RUNTIME_DIR="$k/run" \
        QT_QPA_PLATFORM=offscreen QT_FORCE_STDERR_LOGGING=1 QT_LOGGING_RULES='kdeconnect*.debug=true' dbus-run-session -- kdeconnectd >"$k/log" 2>&1 &
}
aesy_en() {
    local d=$tmp/$1 n=$2; shift 2; mkdir -m 700 "$d"
    "$@" env XDG_RUNTIME_DIR="$d" AESY_STATE="$d/s" AESY_NAME="$n" AESY_DOWNLOADS="$d/bajadas" aesyd 2>"$d.log" &
}
en() { local d=$1; shift; XDG_RUNTIME_DIR=$tmp/$d aesy "$@"; }
ve() { en "$1" devices | rg -q "\"$2\""; }
listo() { rg -q "Daemon start completed" "$tmp/kde-$1/log"; }

# Como en una casa que ya usaba KDE Connect: estaba abierto en los dos cuando llega Aesy.
kde a; kde b en_b; hasta 200 listo a; hasta 200 listo b
aesy_en a Uno; hasta 100 test -S "$tmp/a/aesy.sock"; aesy_en b Dos en_b env; aesy_en c Tres en_b env
prueba "los dos Aesy se encuentran" hasta 100 ve a Dos
prueba "y del otro lado también" hasta 100 ve b Uno
sleep 1
prueba "el KDE Connect de al lado no se ofrece, ni el del otro equipo" bash -c "! XDG_RUNTIME_DIR=$tmp/a aesy devices | rg -v '\"(Dos|Tres)\"'"
prueba "un Aesy de la misma PC tampoco" bash -c "! XDG_RUNTIME_DIR=$tmp/b aesy devices | rg 'Tres'"
# Al revés: Aesy ya estaba y KDE Connect se abre después.
pkill -x kdeconnectd; sleep 0.5; kde b en_b; hasta 200 listo b
oye() { en_b ss -lunp | rg ':1716 ' | rg -q kdeconnectd; }
prueba "con Aesy ya abierto, KDE Connect también oye" hasta 40 oye
[[ $fallas == 0 ]] || { en a devices; en b devices; bat -pp "$tmp/a.log" "$tmp/b.log"; }
exit "$fallas"
