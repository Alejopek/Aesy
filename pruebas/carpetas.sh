#!/usr/bin/env bash
# Carpetas compartidas entre dos Aesy reales: pruebas/red.sh pruebas/carpetas.sh
# Dos comparte; Uno mira, baja y deja.
entorno_b=(HOME="$tmp/b" XDG_CONFIG_HOME="$tmp/b/config")
source "$raiz/pruebas/dos.sh"
mkdir -p "$tmp/b/bajadas" "$tmp/b/config/aesy"
c=$tmp/b/cosas; mkdir -p "$c/Fotos/día 1" "$c/Fotos/.git" "$tmp/b/privado" "$tmp/b/.oculta" "$tmp/fuera"
printf uno > "$c/Fotos/a.txt"; printf dos > "$c/Fotos/día 1/b.txt"; : > "$c/Fotos/vacío"
printf secreto | tee "$tmp/b/privado/clave" "$c/Fotos/.env" "$c/Fotos/.git/config" "$tmp/fuera/clave" "$tmp/b/.oculta/clave" >/dev/null
ln -s "$tmp/b/privado" "$c/Fotos/enlace"; ln -s "$tmp/b/privado/clave" "$c/Fotos/enlace.txt"; mkfifo "$c/Fotos/tubo"
touch -d '2020-01-02' "$c/Fotos/a.txt"; head -c 30M /dev/urandom > "$c/Fotos/grande"
ln -s "$c/Fotos" "$tmp/b/atajo"
a allow Dos files on; b allow Uno files on
python3 -I "$raiz/pruebas/carpetas.py" "$tmp" "$pb"
