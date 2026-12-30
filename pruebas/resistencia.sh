#!/usr/bin/env bash
# Dos Aesy unidos durante un rato largo: pruebas/red.sh pruebas/resistencia.sh [SEGUNDOS]
# Primero quietos, para medir el reposo; después archivos, pings, cortes de red y reinicios del otro sin parar. Avisa si algo crece.
source "$raiz/pruebas/dos.sh"
dura=${1:-60}; quieto=$((dura / 2 < 60 ? dura / 2 : 60))
a allow Dos files on; b allow Uno files on
memoria() { rg -o 'VmRSS:\s+(\d+)' -r '$1' "/proc/$1/status"; }
abiertos() { eza -1 "/proc/$1/fd" </dev/null | wc -l; }
ticks() { python3 -I -c 'import sys; f=open(f"/proc/{sys.argv[1]}/stat").read().rsplit(")",1)[1].split(); print(int(f[11])+int(f[12]))' "$1"; }
# `env` y `nsenter` se reemplazan por el daemon: el proceso es el mismo.
sleep 3; antes=$(ticks "$pa"); sleep "$quieto"; usados=$(($(ticks "$pa") - antes))
cpu=$(python3 -I -c 'import sys,os; print(f"{100*int(sys.argv[1])/os.sysconf("SC_CLK_TCK")/int(sys.argv[2]):.3f}")' "$usados" "$quieto")
echo "      reposo: $cpu % de CPU y $(memoria "$pa") KiB, unidos y quietos $quieto s"
prueba "en reposo usa menos de 0,5 % de CPU" python3 -I -c "exit($cpu >= 0.5)"
head -c 3000000 /dev/urandom > "$tmp/x.bin"
fin=$((SECONDS + dura - quieto)); vueltas=0; rotas=0; peor=0; m0=; f0=
while ((SECONDS < fin)); do
    a send Dos "$tmp/x.bin" >/dev/null 2>&1 && cmp -s "$tmp/x.bin" "$tmp/b/bajadas/x.bin" || rotas=$((rotas + 1))
    rm -f -- "$tmp"/b/bajadas/x*.bin
    b ping Uno >/dev/null 2>&1 || rotas=$((rotas + 1))
    if ((vueltas % 5 == 4)); then
        if ((vueltas % 2)); then kill "$pb"; wait "$pb" 2>/dev/null || true; prender_b
        else ip link set va down; sleep 1; ip link set va up; ip route replace default dev va; fi
        t=$(date +%s%N); hasta 1500 ve a Dos conectado && hasta 500 a ping Dos || rotas=$((rotas + 1))
        t=$((($(date +%s%N) - t) / 1000000)); ((t > peor)) && peor=$t
    fi
    vueltas=$((vueltas + 1))
    # Recién con todo usado una vez se sabe cuánto ocupa.
    if ((vueltas == 10)); then m0=$(memoria "$pa") f0=$(abiertos "$pa"); fi
    # Si se corta antes, queda lo medido hasta ahí.
    ((vueltas % 500 == 0)) && echo "      a los $SECONDS s: $vueltas vueltas, $rotas fallidas, peor vuelta $peor ms, $(memoria "$pa") KiB, $(abiertos "$pa") archivos"
    ((dura > 600)) && sleep 5
done
m1=$(memoria "$pa") f1=$(abiertos "$pa")
echo "      $vueltas vueltas, $rotas fallidas, peor vuelta a unirse $peor ms; memoria ${m0:-?} -> $m1 KiB, archivos abiertos ${f0:-?} -> $f1"
prueba "ninguna vuelta falló" test "$rotas" = 0
prueba "la memoria no crece más de 4 MiB ni pasa de 40" test "$((m1 - ${m0:-$m1}))" -lt 4096 -a "$m1" -lt 40960
prueba "no quedan archivos abiertos" test "$((f1 - ${f0:-$f1}))" -le 2
[[ $fallas == 0 ]] || { bat -pp "$tmp/a.log" | tail -20; }
exit "$fallas"
