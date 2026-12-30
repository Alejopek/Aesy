#!/usr/bin/env bash
# Dibuja cada pantalla en un archivo, sin abrir ventanas. Uso: pruebas/ventana/fotos.sh CARPETA [ESCENA...]
set -euo pipefail
cd "$(dirname "$0")/../.."
out=$1; shift
mkdir -p "$out"
scenes=("$@")
((${#scenes[@]})) || scenes=(nadie equipo enviando codigo sinred nuevo impostor apagado)
tmp=$(mktemp -d)
trap 'kill $(jobs -p) 2>/dev/null || true; rm -rf -- "$tmp"' EXIT
for scene in "${scenes[@]}"; do
    (
        dir="$tmp/$scene"; mkdir -p "$dir"
        if [[ $scene != apagado ]]; then
            python3 -I pruebas/ventana/daemon.py "$dir/s" "$scene" "$dir/pedidos" &
            fake=$!
            trap 'kill $fake 2>/dev/null || true' EXIT
            for _ in {1..50}; do [[ -S $dir/s ]] && break; sleep 0.05; done
        fi
        AESY_SOCKET="$dir/s" AESY_CONFIG="$dir/config" LANG="${LANG_PRUEBA:-es_AR.UTF-8}" LC_ALL="" DBUS_SESSION_BUS_ADDRESS="" XDG_RUNTIME_DIR="$dir" \
            timeout 30 build/aesy-ventana --headless-render "$out/$scene.png" --frames "${CUADROS:-1500}" >"$dir/salida" || { cat "$dir/salida"; echo "FALLA $scene"; }
    ) &
done
wait $(jobs -p) 2>/dev/null || true
