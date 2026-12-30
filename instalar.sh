#!/usr/bin/env bash
# Instala lo compilado en `build/` para esta persona, sin root. `--quitar` lo deshace y conserva el estado.
set -euo pipefail
cd -- "$(dirname -- "$0")"
bin=$HOME/.local/bin unidades=${XDG_CONFIG_HOME:-$HOME/.config}/systemd/user
if [[ ${1:-} == --quitar ]]; then
    systemctl --user disable --now aesy.service || true
    rm -f -- "$bin"/{aesy,aesyd,aesy-ventana} "$unidades/aesy.service" "$unidades/aesy.service.d/descargas.conf"
    systemctl --user daemon-reload
    exit
fi
descargas=$(xdg-user-dir DOWNLOAD 2>/dev/null || echo "$HOME/Downloads")
# Las carpetas tienen que existir antes de que systemd arme el encierro.
install -d -- "$bin" "$unidades/aesy.service.d" "$descargas"
install -d -m 700 -- "${XDG_DATA_HOME:-$HOME/.local/share}/aesy"
install -m 755 -- build/aesy build/aesyd build/aesy-ventana "$bin/"
install -m 644 -- daemon/aesy.service "$unidades/aesy.service"
printf '[Service]\nReadWritePaths="%s" "%s"\n' "${descargas//%/%%}" "${XDG_DATA_HOME:-$HOME/.local/share}/aesy" >"$unidades/aesy.service.d/descargas.conf"
systemctl --user daemon-reload
systemctl --user enable --now aesy.service
