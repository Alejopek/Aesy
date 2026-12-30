#!/usr/bin/env bash
# `instalar.sh` en carpetas descartables y con un systemctl falso: no toca nada de quien prueba.
set -euo pipefail
raiz=$(cd -- "$(dirname -- "$0")/.." && pwd)
tmp=$(mktemp -d); trap 'rm -rf -- "$tmp"' EXIT
fallas=0
prueba() { local que=$1; shift; if "$@"; then echo "OK    $que"; else echo "FALLA $que"; fallas=$((fallas + 1)); fi; }
mkdir -p "$tmp"/{app/build,app/daemon,app/desktop,falso}
cp "$raiz/instalar.sh" "$tmp/app/"; cp "$raiz/daemon/aesy.service" "$tmp/app/daemon/"; cp -r "$raiz/desktop/recursos" "$tmp/app/desktop/"
printf '#!/bin/sh\necho "$@" >>"$HOME/ordenes"\n' >"$tmp/falso/systemctl"
chmod +x "$tmp"/falso/*
version() { for f in aesy aesyd aesy-ventana; do printf '#!/bin/sh\n# %s %s\ntouch "$HOME/abierta"\n' "$f" "$1" >"$tmp/app/build/$f"; done; }
casa() { h=$tmp/$1; mkdir -p "$h"; b=$h/.local/bin; l=$h/.local/share/aesy/instalado; }
correr() { env -i HOME="$h" PATH="$tmp/falso:$PATH" LANG=C.UTF-8 bash "$tmp/app/instalar.sh" "$@" >"$tmp/salida" 2>&1; }
no() { ! "$@"; }
cuantos() { find "$h" -type f ! -name ordenes ! -name abierta | wc -l; }
vale() { [[ $1 == "$2" ]]; }

version 1
casa 'Casa %f & co'
prueba "instala" correr
prueba "seis archivos y la lista" vale "$(cuantos)" 7
if command -v gio >/dev/null; then
    env HOME="$h" gio launch "$h/.local/share/applications/aesy.desktop" 2>/dev/null || true; sleep 0.3
    prueba "el lanzador abre la ventana aunque la ruta tenga % y espacios" test -e "$h/abierta"
fi
cp "$b/aesy" "$tmp/aesy-1"
version 2
prueba "actualiza" correr
prueba "la lista tiene solo lo de ahora" vale "$(wc -l <"$l")" 7
prueba "queda la versión nueva" cmp -s "$b/aesy" "$tmp/app/build/aesy"
prueba "reinicia el servicio" vale "$(tail -n 1 "$h/ordenes")" "--user restart aesy.service"
elegido="$h/.local/share/icons/hicolor/scalable/apps/aesy.svg"
echo '<svg>mío</svg>' >"$elegido"
prueba "un ícono que puso la persona no se pisa" no correr
echo '<svg><!-- aesy: -->otro</svg>' >"$elegido"
prueba "el ícono elegido en la ventana no traba la actualización" correr
prueba "y vuelve el de fábrica, que la ventana cambia al abrir" cmp -s "$elegido" "$tmp/app/desktop/recursos/aesy.svg"
cp "$tmp/aesy-1" "$b/aesy"; echo otro >"$h/.local/share/icons/hicolor/scalable/apps/aesy.svg"
prueba "no pisa lo que cambió" no correr
prueba "quitar anda" correr --quitar
prueba "quitar deja lo que cambió, aunque sea una versión anterior" vale "$(cuantos)" 2

casa ajeno; mkdir -p "$b"; echo mío >"$b/aesyd"
prueba "no pisa un archivo ajeno" no correr
prueba "ni pone nada" vale "$(cuantos)" 1

for que in archivo enlace duro; do
    casa "lista-$que"; mkdir -p "${l%/*}"; echo mío >"$h/testigo"
    case $que in archivo) cp "$h/testigo" "$l";; enlace) ln -s "$h/testigo" "$l";; duro) ln "$h/testigo" "$l";; esac
    prueba "una lista ajena ($que) no se usa al instalar" no correr
    prueba "ni al quitar ($que)" no correr --quitar
    prueba "y sigue igual ($que)" vale "$(cat "$h/testigo" "$l")" $'mío\nmío'
done

casa incompleta; mv "$tmp/app/build/aesy-ventana" "$tmp/"
prueba "si falta algo no instala" no correr
prueba "y no queda nada a medias" vale "$(cuantos)" 0
mv "$tmp/aesy-ventana" "$tmp/app/build/"

casa cortada; correr; version 3
printf '#!/bin/sh\nfor d; do :; done\n[ "$d" = "$HOME/.local/bin/aesyd" ] && exit 1\nexec %s "$@"\n' "$(command -v install)" >"$tmp/falso/install"; chmod +x "$tmp/falso/install"
prueba "se corta en el medio" no correr
rm "$tmp/falso/install"
prueba "y la próxima vez reconoce las dos versiones" correr
prueba "sin basura" vale "$(cuantos)" 7

casa 'con"comilla'
prueba "una ruta con comillas se rechaza" no correr
prueba "antes de tocar nada" vale "$(cuantos)" 0
exit "$fallas"
