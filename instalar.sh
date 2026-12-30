#!/usr/bin/env bash
# Instala lo compilado en `build/` para esta persona, sin root. `--quitar` lo deshace y conserva el estado.
set -euo pipefail
cd -- "$(dirname -- "$0")"
datos=${XDG_DATA_HOME:-$HOME/.local/share}
bin=$HOME/.local/bin unidades=${XDG_CONFIG_HOME:-$HOME/.config}/systemd/user
lanzador=$datos/applications/aesy.desktop icono=$datos/icons/hicolor/scalable/apps/aesy.svg
puestos=("$bin"/{aesy,aesyd,aesy-ventana} "$unidades/aesy.service" "$unidades/aesy.service.d/descargas.conf" "$lanzador" "$icono")
# Lo que puso este script, una ruta por línea: lo demás no se pisa ni se borra.
lista=$datos/aesy/instalado
propio() { grep -qxFs -- "$1" "$lista"; }
if [[ ${1:-} == --quitar ]]; then
    if propio "$unidades/aesy.service"; then systemctl --user disable --now aesy.service || true; fi
    for f in "${puestos[@]}"; do if propio "$f"; then rm -f -- "$f"; fi; done
    rm -f -- "$lista"
    systemctl --user daemon-reload
    exit
fi
for f in "${puestos[@]}"; do
    if [[ -e $f || -L $f ]] && ! propio "$f"; then
        echo "Ya existe $f y no lo puso este instalador. Movelo o borralo, y probá de nuevo." >&2
        exit 1
    fi
done
descargas=$(xdg-user-dir DOWNLOAD 2>/dev/null || echo "$HOME/Downloads")
# Las carpetas tienen que existir antes de que systemd arme el encierro.
install -d -- "$bin" "$unidades/aesy.service.d" "$descargas"
install -d -m 700 -- "$datos/aesy"
printf '%s\n' "${puestos[@]}" >"$lista"
install -m 755 -- build/aesy build/aesyd build/aesy-ventana "$bin/"
install -m 644 -- daemon/aesy.service "$unidades/aesy.service"
install -D -m 644 -- desktop/recursos/aesy.svg "$icono"
install -d -- "${lanzador%/*}"
# Quien abre los lanzadores no siempre tiene ~/.local/bin en su PATH. En `Exec`, `%` es un código, y GLib busca el
# programa antes de traducirlo: por eso va con `env`.
texto=$(<desktop/recursos/aesy.desktop) orden="Exec=env \"${bin//%/%%}/aesy-ventana\""
printf '%s\n' "${texto/Exec=aesy-ventana/"$orden"}" >"$lanzador"
printf '[Service]\nReadWritePaths="%s" "%s"\n' "${descargas//%/%%}" "${datos//%/%%}/aesy" >"$unidades/aesy.service.d/descargas.conf"
systemctl --user daemon-reload
systemctl --user enable --now aesy.service
