#!/usr/bin/env bash
# Instala lo compilado en `build/` para esta persona, sin root. `--quitar` lo deshace y conserva el estado.
set -euo pipefail
cd -- "$(dirname -- "$0")"
datos=${XDG_DATA_HOME:-$HOME/.local/share}
bin=$HOME/.local/bin unidades=${XDG_CONFIG_HOME:-$HOME/.config}/systemd/user
lanzador=$datos/applications/aesy.desktop icono=$datos/icons/hicolor/scalable/apps/aesy.svg
encierro=$unidades/aesy.service.d/descargas.conf
puestos=("$bin"/{aesy,aesyd,aesy-ventana} "$unidades/aesy.service" "$encierro" "$lanzador" "$icono")
# La suma de cada archivo que puso este script. Lo que no esté, o ya no sea igual, no se pisa ni se borra.
lista=$datos/aesy/instalado titulo='# Lo que puso instalar.sh de Aesy. No lo edites: sirve para no tocar lo que no es suyo.'
propio() { [[ -f $1 && ! -L $1 ]] && grep -qxFs -- "$(sha256sum -- "$1")" "$lista"; }
if [[ -L $lista ]] || [[ -e $lista && $(head -n 1 -- "$lista") != "$titulo" ]]; then
    echo "$lista no lo hizo este instalador. Fijate qué es antes de seguir." >&2
    exit 1
fi
# Se cambia entera y de una vez: nunca se escribe adentro de la que está.
anotar() { local t; t=$(mktemp -- "$lista.XXXXXX"); { echo "$titulo"; cat; } >"$t"; mv -f -- "$t" "$lista"; }
if [[ ${1:-} == --quitar ]]; then
    if propio "$unidades/aesy.service"; then systemctl --user disable --now aesy.service || true; fi
    for f in "${puestos[@]}"; do
        if propio "$f"; then rm -f -- "$f"; elif [[ -e $f || -L $f ]]; then echo "Dejo $f: no es lo que puso este instalador." >&2; fi
    done
    rm -f -- "$lista"
    systemctl --user daemon-reload
    exit
fi
descargas=$(xdg-user-dir DOWNLOAD 2>/dev/null || echo "$HOME/Downloads")
# Estas rutas van a un lanzador y a una unidad de systemd, y cada uno entiende las comillas a su manera.
if [[ $bin$datos$descargas == *[\"\\\`\$$'\n']* ]]; then
    echo "No sé instalar en una ruta con comillas, barras invertidas, \$ o saltos de línea." >&2
    exit 1
fi
for f in "${puestos[@]}"; do
    if [[ -e $f || -L $f ]] && ! propio "$f"; then
        echo "Ya existe $f y no es lo que puso este instalador. Movelo o borralo, y probá de nuevo." >&2
        exit 1
    fi
done
# Todo se arma aparte: si falta algo, no queda instalado a medias.
arma=$(mktemp -d)
trap 'rm -rf -- "$arma"' EXIT
poner() { install -D -m "$1" -- "$2" "$arma$3"; }
for f in aesy aesyd aesy-ventana; do poner 755 "build/$f" "$bin/$f"; done
poner 644 daemon/aesy.service "$unidades/aesy.service"
poner 644 desktop/recursos/aesy.svg "$icono"
# Quien abre los lanzadores no siempre tiene ~/.local/bin en su PATH. En `Exec`, `%` es un código, y GLib busca el
# programa antes de traducirlo: por eso va con `env`.
texto=$(<desktop/recursos/aesy.desktop) orden="Exec=env \"${bin//%/%%}/aesy-ventana\""
poner 644 /dev/stdin "$lanzador" <<<"${texto/Exec=aesy-ventana/"$orden"}"
poner 644 /dev/stdin "$encierro" <<<"[Service]
ReadWritePaths=\"${descargas//%/%%}\" \"${datos//%/%%}/aesy\""
# Las carpetas tienen que existir antes de que systemd arme el encierro.
install -d -- "$bin" "$descargas"
install -d -m 700 -- "$datos/aesy"
sumas=$(for f in "${puestos[@]}"; do echo "$(sha256sum <"$arma$f" | cut -d ' ' -f 1)  $f"; done)
# Mientras se copia valen las dos versiones: si se corta en el medio, la próxima vez reconoce lo que haya quedado.
{ if [[ -f $lista ]]; then tail -n +2 -- "$lista"; fi; echo "$sumas"; } | anotar
for f in "${puestos[@]}"; do install -D -m "$(stat -c %a -- "$arma$f")" -- "$arma$f" "$f"; done
anotar <<<"$sumas"
systemctl --user daemon-reload
systemctl --user enable aesy.service
# Al actualizar, el que está corriendo es el anterior.
systemctl --user restart aesy.service
