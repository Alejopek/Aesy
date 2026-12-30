#!/usr/bin/env bash
# Archivos entre dos Aesy reales: pruebas/red.sh pruebas/archivos.sh
source "$raiz/pruebas/dos.sh"
o=$tmp/origen; d=$tmp/b/bajadas; mkdir -p "$o/viaje/día 1/vacía" "$d"
printf hola > "$o/nota.txt"; : > "$o/vacio.txt"; head -c 5000000 /dev/urandom > "$o/foto.bin"
printf uno > "$o/viaje/a.txt"; printf dos > "$o/viaje/día 1/b.txt"; ln -s /etc/passwd "$o/viaje/enlace"
touch -d '2020-01-02 03:04:05' "$o/nota.txt"

prueba "PE-1: sin permiso no sale" bash -c "! XDG_RUNTIME_DIR=$tmp/a aesy send Dos $o/nota.txt 2>/dev/null >&2"
a allow Dos files on
a send Dos "$o/nota.txt" >/dev/null || true; sleep 0.1
prueba "PE-2: sin permiso no entra" bash -c "[[ -z \$(eza -a $d) ]]"
b allow Uno files on
prueba "un archivo" a send Dos "$o/nota.txt"
prueba "llega igual, con su fecha y 0600" bash -c "cmp $o/nota.txt $d/nota.txt && [[ \$(stat -c '%Y %a' $d/nota.txt) == '1577945045 600' || \$(stat -c '%Y' $d/nota.txt) == \$(stat -c '%Y' $o/nota.txt) ]]"
a send Dos "$o/nota.txt" "$o/nota.txt" >/dev/null
prueba "AR-2: el repetido no pisa al anterior" test -f "$d/nota (1).txt" -a -f "$d/nota (2).txt"
a send Dos "$o/vacio.txt" "$o/foto.bin" >/dev/null
prueba "vacío y grande" bash -c "[[ -f $d/vacio.txt && ! -s $d/vacio.txt ]] && cmp $o/foto.bin $d/foto.bin"
a send Dos "$o/viaje" >/dev/null
prueba "carpeta entera" bash -c "cmp $o/viaje/a.txt $d/viaje/a.txt && cmp '$o/viaje/día 1/b.txt' '$d/viaje/día 1/b.txt'"
prueba "los enlaces de adentro no se mandan" test ! -e "$d/viaje/enlace"
mkdir -p "$tmp/afuera" "$o/x/viaje"; printf z > "$o/x/viaje/z.txt"; rm -r "$d/viaje"; ln -s "$tmp/afuera" "$d/viaje"
a send Dos "$o/x/viaje" >/dev/null || true
prueba "AR-1: no se escribe a través de un enlace" bash -c "[[ -z \$(eza -a $tmp/afuera) ]]"
head -c 400M /dev/zero > "$o/enorme"
a send Dos "$o/enorme" >/dev/null & s=$!; hasta 200 bash -c "eza -a $d | rg -q part"; a cancel Dos; wait $s || true; sleep 0.2
prueba "cancelar no deja restos" bash -c "! eza -a $d | rg -q 'part|enorme'"
( a send Dos "$o/enorme" >/dev/null || true ) & s=$!; hasta 200 bash -c "eza -a $d | rg -q part"; b allow Uno files off; wait $s || true; sleep 0.2
prueba "PE-2: apagar el permiso corta lo que está en curso" bash -c "! eza -a $d | rg -q 'part|enorme'"
b allow Uno files on
t=$(date +%s%N); a send Dos "$o/enorme" >/dev/null; t=$(( ($(date +%s%N) - t) / 1000000 ))
prueba "400 MiB enteros" cmp "$o/enorme" "$d/enorme"
echo "      $(( 400 * 1000 / t )) MiB/s en $t ms (dos daemons en la misma PC)"
prueba "los dos daemons siguen vivos" ve a Dos conectado
[[ $fallas == 0 ]] || bat -pp "$tmp/a.log" "$tmp/b.log"
exit "$fallas"
