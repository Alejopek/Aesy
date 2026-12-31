#!/usr/bin/env bash
# LO-3: el daemon arranca con `daemon/aesy.service` tal cual, en una unidad temporal, sin red y con otras carpetas: no toca el
# escritorio ni el estado de quien prueba.
set -euo pipefail
raiz=$(cd -- "$(dirname -- "$0")/.." && pwd)
dir=$(mktemp -d -p "$HOME/.cache" aesy-prueba.XXXX) unidades=$XDG_RUNTIME_DIR/systemd/user
quitar() {
    systemctl --user stop aesy-prueba 2>/dev/null || true
    rm -rf -- "$dir" "$unidades"/aesy-prueba{,-adentro}.service
    systemctl --user daemon-reload
}
trap quitar EXIT
mkdir -p "$unidades" "$dir/falso" "$dir/run"; chmod 700 "$dir/run"
cp "$raiz/build/aesyd" "$dir/aesyd"
printf '#!/bin/sh\ncat "%s/descargas"\n' "$dir" >"$dir/falso/xdg-user-dir"; chmod +x "$dir/falso/xdg-user-dir"
echo "$dir/Bajadas ñ" >"$dir/descargas"
fallas=0
prueba() { local que=$1; shift; if "$@" >/dev/null 2>&1; then echo "OK    $que"; else echo "FALLA $que"; fallas=1; fi; }
# unidad NOMBRE ORDEN: la de verdad, con otra orden y otras carpetas.
unidad() {
    sed "s|^ExecStart=.*|ExecStart=$2|; s|%h/.local/bin|$dir|; s|%E|$dir/cfg|g; s|%t|$dir/run|g; /^Restart/d; /^PartOf/d; /^After/d
        s|^\[Service\]|&\nPrivateNetwork=yes\nUnsetEnvironment=WAYLAND_DISPLAY DBUS_SESSION_BUS_ADDRESS\nEnvironment=PATH=$dir/falso:/usr/bin XDG_RUNTIME_DIR=$dir/run XDG_CONFIG_HOME=$dir/cfg XDG_DATA_HOME=$dir/datos|" \
        "$raiz/daemon/aesy.service" >"$unidades/$1.service"
    systemctl --user daemon-reload
}
unidad aesy-prueba "$dir/aesyd"
systemctl --user start aesy-prueba
for _ in $(seq 100); do [[ -S $dir/run/aesy.sock ]] && break; sleep 0.02; done
responde() { XDG_RUNTIME_DIR=$dir/run "$raiz/build/aesy" devices; }
prueba "arranca y responde con todo restringido" responde
prueba "guarda lo suyo" test -s "$dir/datos/aesy/device_id"
pid=$(systemctl --user show -P MainPID aesy-prueba)
enlace() { [[ $(readlink "$(tr '\0' '\n' <"/proc/$pid/environ" | sed -n 's/^AESY_DOWNLOADS_LINK=//p')") == "$(<"$dir/descargas")" ]]; }
prueba "sabe cuál es la carpeta de descargas de la unidad" enlace
prueba "sin privilegios nuevos" grep -q '^NoNewPrivs:.*1' "/proc/$pid/status"
prueba "con filtro de llamadas al sistema" grep -q '^Seccomp:.*2' "/proc/$pid/status"
prueba "sin capacidades" grep -q '^CapEff:.*0000000000000000' "/proc/$pid/status"
systemctl --user status aesy-prueba --no-pager -n 5 2>/dev/null | sed -n '1,12p'
no_corre() { unidad aesy-prueba-adentro /usr/bin/true; ! una_vez; }
una_vez() { sed -i 's|^\[Service\]|&\nType=oneshot|' "$unidades/aesy-prueba-adentro.service"; systemctl --user daemon-reload; systemctl --user start aesy-prueba-adentro; }
prueba "no puede ejecutar otros programas" no_corre
# Adentro no se puede ejecutar nada, así que los archivos se prueban en una unidad igual salvo por eso.
adentro() {
    echo "$1" >"$dir/orden"
    unidad aesy-prueba-adentro "/bin/sh $dir/orden"
    sed -i '/ExecPaths=/d' "$unidades/aesy-prueba-adentro.service"
    una_vez
}
prueba "escribe en su estado" adentro "touch '$dir/datos/aesy/si'"
prueba "y en Descargas, se llame como se llame" adentro "touch '$dir/Bajadas ñ/si'"
prueba "no escribe en el resto de la carpeta personal" adentro "! touch '$HOME/.cache/aesy-no'"
prueba "ni en la configuración" adentro "! touch '$HOME/.config/aesy-no'"
prueba "ni cambia adónde puede escribir" adentro "! ln -sfn / '$dir/cfg/aesy/descargas'"
# Sin carpeta de descargas, `xdg-user-dir` contesta la carpeta personal: no se abre entera.
sola=$dir/sola; mkdir "$sola"; echo "$sola" >"$dir/descargas"
sin_descargas() {
    echo "! touch '$sola/no' && touch '$sola/Downloads/si'" >"$dir/orden"
    unidad aesy-prueba-adentro "/bin/sh $dir/orden"
    sed -i "/ExecPaths=/d; s|^Environment=|&HOME=$sola |" "$unidades/aesy-prueba-adentro.service"
    una_vez
}
prueba "sin carpeta de descargas no se abre la personal" sin_descargas
# AR-5: la carpeta que eligió la persona en la ventana. Si no sirve, todo sigue llegando a Descargas.
elegida() { # CARPETA ORDEN
    printf %s "$1" >"$dir/cfg/aesy/carpeta"
    echo "$2" >"$dir/orden"
    unidad aesy-prueba-adentro "/bin/sh $dir/orden"
    sed -i "/ExecPaths=/d; s|^Environment=|&HOME=$sola |" "$unidades/aesy-prueba-adentro.service"
    una_vez
}
mkdir -p "$sola/Mis cosas ñ" "$sola/.oculta" "$sola/Fotos"; ln -s "$sola" "$sola/Fotos/vuelta"
a_descargas="[ \"\$(readlink '$dir/cfg/aesy/descargas')\" = '$sola/Downloads' ] && touch '$sola/Downloads/si'"
prueba "escribe en la carpeta elegida" elegida "$sola/Mis cosas ñ" "touch '$sola/Mis cosas ñ/si' && ! touch '$sola/Downloads/no' && ! touch '$sola/no'"
prueba "y no puede elegir otra" elegida "$sola/Mis cosas ñ" "! touch '$dir/cfg/aesy/carpeta'"
for mala in "$sola" "$sola/" / /home "$sola/Fotos/vuelta" "$sola/.oculta" "$sola/no está" "" "Fotos" /tmp /usr; do
    prueba "elegir «$mala» no abre nada" elegida "$mala" "$a_descargas && ! touch '$sola/no' && ! touch '$sola/.oculta/no'"
done
rm "$dir/cfg/aesy/carpeta"
# CA-5: en las compartidas se escribe, y solo en las que `core` dejaría mostrar.
compartidas() { # ORDEN CARPETA…
    printf '%s\n' "${@:2}" >"$dir/cfg/aesy/compartidas"
    en_sola "$1"
}
en_sola() { # ORDEN
    echo "$1" >"$dir/orden"
    unidad aesy-prueba-adentro "/bin/sh $dir/orden"
    sed -i "/ExecPaths=/d; s|^Environment=|&HOME=$sola |" "$unidades/aesy-prueba-adentro.service"
    una_vez
}
mkdir -p "$sola/Fotos/.git" "$sola/Fotos/día 1"; ln -s "$sola/.oculta" "$sola/disimulada"; ln -s "$sola/Fotos" "$sola/atajo"
prueba "escribe en las compartidas y en nada más" compartidas "touch '$sola/Fotos/día 1/si' '$sola/Mis cosas ñ/si' && ! touch '$sola/no' && ! touch '$sola/.oculta/no'" "$sola/Fotos" "$sola/Mis cosas ñ"
prueba "un enlace elegido abre la carpeta a la que lleva" compartidas "touch '$sola/Fotos/si'" "$sola/atajo"
prueba "no abre ninguna de las que no se pueden compartir" compartidas "[ ! -L '$dir/cfg/aesy/compartida-1' ] && ! touch '$sola/no' && ! touch '$sola/.oculta/no' && ! touch '$sola/Fotos/.git/no'" \
    "$sola" "$sola/" / /home /etc /tmp "$sola/Fotos/vuelta" "$sola/.oculta" "$sola/disimulada" "$sola/Fotos/.git" "$sola/no está" "" "Fotos"
prueba "la que se deja de compartir se cierra" compartidas "! touch '$sola/Fotos/no'" "$sola/Mis cosas ñ"
printf %s "$sola/Fotos" >"$dir/cfg/aesy/compartidas"
prueba "una lista a mano, sin el último salto de renglón, vale igual" en_sola "touch '$sola/Fotos/si'"
chmod 000 "$dir/cfg/aesy/compartidas"
prueba "una lista ilegible no abre nada ni impide arrancar" en_sola "! touch '$sola/Fotos/no'"
rm -f "$dir/cfg/aesy/compartidas"
# El daemon de verdad, con el encierro puesto, las abre por `/proc/self/fd`.
echo "$sola/Fotos" >"$dir/cfg/aesy/compartidas"
systemctl --user stop aesy-prueba
unidad aesy-prueba "$dir/aesyd"
sed -i "s|^Environment=|&HOME=$sola |" "$unidades/aesy-prueba.service"; systemctl --user daemon-reload; systemctl --user start aesy-prueba
las_ve() { for _ in $(seq 50); do responde && break; sleep 0.02; done; XDG_RUNTIME_DIR=$dir/run timeout 0.5 "$raiz/build/aesy" watch >"$dir/avisos" || true; grep -q '"name":"Fotos".*"ok":true' "$dir/avisos"; }
prueba "encerrado también puede mostrar las compartidas" las_ve
rm "$dir/cfg/aesy/compartidas"

if compgen -G "$HOME/.ssh/*" >/dev/null; then prueba "no ve las claves SSH" adentro "! ls '$HOME'/.ssh/*"; fi
exit $fallas
