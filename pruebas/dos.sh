# Dos Aesy emparejados en redes aisladas. Para usar con `source` desde un guion de `red.sh`.
# `entorno_a` y `entorno_b` agregan variables a cada daemon.
a() { XDG_RUNTIME_DIR=$tmp/a aesy "$@"; }
b() { XDG_RUNTIME_DIR=$tmp/b aesy "$@"; }
# La carpeta, como la elige la persona en la ventana.
prender_a() { env -u AESY_DOWNLOADS -u AESY_DOWNLOADS_LINK HOME="$tmp/a" XDG_RUNTIME_DIR=$tmp/a XDG_CONFIG_HOME="$tmp/a/config" AESY_STATE=$tmp/a/s AESY_NAME=Uno "${entorno_a[@]}" aesyd 2>>"$tmp/a.log" & pa=$!; }
# Con `exec`, $pb es el daemon y no un shell que lo espera.
prender_b() {
    # La carpeta, como la deja anotada la unidad de systemd.
    ln -sfn "$tmp/b/bajadas" "$tmp/b/descargas"
    ( export XDG_RUNTIME_DIR=$tmp/b AESY_DOWNLOADS_LINK=$tmp/b/descargas AESY_STATE=$tmp/b/s AESY_NAME=Dos
      exec nsenter --net="/proc/$otra/ns/net" --preserve-credentials -- env "${entorno_b[@]}" "$(command -v aesyd)" ) 2>>"$tmp/b.log" & pb=$!
}
# Espera hasta N centésimas a que se cumpla una orden.
hasta() { local n=$1; shift; for _ in $(seq "$n"); do if "$@" >/dev/null 2>&1; then return 0; fi; sleep 0.01; done; return 1; }
ok() { echo "OK    $1"; }
mal() { echo "FALLA $1"; fallas=$((fallas + 1)); }
prueba() { local que=$1; shift; if "$@"; then ok "$que"; else mal "$que"; fi; }
ve() { "$1" devices | rg -q "\"$2\"  $3"; }
fallas=0
mkdir -m 700 "$tmp/a" "$tmp/b"
mkdir -p "$tmp/a/bajadas" "$tmp/a/config/aesy" "$tmp/config/aesy"
printf %s "$tmp/a/bajadas" | tee "$tmp/a/config/aesy/carpeta" >"$tmp/config/aesy/carpeta"
[[ -v entorno_a ]] || entorno_a=()
[[ -v entorno_b ]] || entorno_b=()
prender_a; prender_b
hasta 800 ve a Dos 'sin emparejar' && a pair Dos && hasta 300 rg -q 'código' <(b devices) || true
hasta 300 ve b Uno 'sin emparejar'
codigo=$(b devices | rg -o 'código (\w+)' -r '$1')
b confirm Uno "$codigo"; a confirm Dos "$codigo"
hasta 300 ve a Dos conectado || { mal "no se emparejaron"; bat -pp "$tmp/a.log" "$tmp/b.log"; exit 1; }
