#!/usr/bin/env bash
# Qué parte del enlace aprovecha un envío, contra iperf3 en el mismo enlace: pruebas/red.sh pruebas/velocidad.sh [MBIT…]
# Imita la velocidad y la demora de un Wi-Fi, no sus cortes ni sus interferencias: eso se mide con el teléfono.
velocidades=("$@"); [[ ${#velocidades[@]} -gt 0 ]] || velocidades=(100 400 800)
source "$raiz/pruebas/dos.sh"
o=$tmp/origen; mkdir -p "$o"
a allow Dos files on; b allow Uno files on
for v in "${velocidades[@]}"; do
    tc qdisc replace dev va root handle 1: netem rate "${v}mbit" delay 2ms limit 4000
    en_b tc qdisc replace dev vb root handle 1: netem delay 2ms limit 4000
    # Unos cuatro segundos de datos que no se pueden comprimir.
    n=$((v * 500000)); head -c "$n" /dev/urandom > "$o/f$v"
    en_b iperf3 -s -1 -D --logfile /dev/null; sleep 0.3
    techo=$(iperf3 -c 10.77.0.2 -t 4 -J | python3 -I -c 'import json,sys; print(int(json.load(sys.stdin)["end"]["sum_received"]["bits_per_second"]))')
    t=$(date +%s%N); a send Dos "$o/f$v" >/dev/null; t=$(($(date +%s%N) - t))
    cmp "$o/f$v" "$tmp/b/bajadas/f$v"; rm "$tmp/b/bajadas/f$v" "$o/f$v"
    parte=$((n * 8 * 1000000000 / t * 100 / techo))
    prueba "$v Mbit/s: $((n * 8 * 1000 / t)) contra $((techo / 1000000)) de iperf3 = $parte %" test "$parte" -ge 80
done
exit "$fallas"
