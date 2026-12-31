#!/usr/bin/env bash
# Compila lo que se reparte y lo deja en `build/paquetes/aesy-VERSIÓN-linux-x86_64/usr`. Va adentro del Ubuntu 24.04 de
# `ubuntu.sh`: así anda con la glibc 2.39 y las que vengan. Compilado en Arch pediría la de Arch.
set -euo pipefail
cd -- "$(dirname -- "$0")/.."
. paquetes/version.sh
# Para cualquier x86-64: si no, Blood pide un procesador con AVX2, de 2013 en adelante.
export BLOOD_CPU=generic
export CC=/usr/lib/llvm22/bin/clang CARGO_TARGET_X86_64_UNKNOWN_LINUX_GNU_LINKER=/usr/lib/llvm22/bin/clang
wgpu=$HOME/.local/wgpu-native
(cd native/wgpu && sha256sum --status -c "$wgpu/receta") || native/wgpu/instalar.sh
mkdir -p build
BLOOD_CC=$CC blood build daemon -o build/aesyd
BLOOD_CC=$CC blood build cli -o build/aesy
BLOOD_CC=$wgpu/bin/wgpu-clang blood build desktop -o build/aesy-ventana

rm -rf -- "$raiz"
install -D -m 755 -t "$raiz/usr/bin" build/{aesy,aesyd,aesy-ventana}
install -D -m 755 -t "$raiz/usr/lib/aesy" "$wgpu/lib/libwgpu_native.so"
strip --strip-unneeded "$raiz"/usr/bin/* "$raiz"/usr/lib/aesy/*.so
patchelf --set-rpath '$ORIGIN/../lib/aesy' "$raiz/usr/bin/aesy-ventana"

# La letra. pkg/ui abre un archivo por grosor, y Rubik se publica en uno solo con todos adentro.
letra=https://raw.githubusercontent.com/googlefonts/rubik/e337a5f69a9bea30e58d05bd40184d79cc099628
bajar "$letra/fonts/variable/Rubik%5Bwght%5D.ttf" 1b3a7437ba2af80e465e773ed60c5036d1ba6ace492d89046dbcf18fb31e4e88 "$arma/Rubik.ttf"
bajar "$letra/OFL.txt" 472cbe7c25441df63e9c7864b43eb3c0f4b3df950c66a76224e6cfe1eae843fb "$arma/OFL.txt"
for g in Regular:400 Medium:500 SemiBold:600; do
    fonttools varLib.instancer -q --update-name-table -o "$raiz/usr/lib/aesy/Rubik-${g%:*}.ttf" "$arma/Rubik.ttf" "wght=${g#*:}"
done

install -D -m 644 -t "$raiz/usr/share/applications" desktop/recursos/aesy.desktop
install -D -m 644 -t "$raiz/usr/share/icons/hicolor/scalable/apps" desktop/recursos/aesy.svg
install -D -m 644 -t "$raiz/usr/share/metainfo" paquetes/io.github.alejopek.aesy.metainfo.xml
install -D -m 644 /dev/stdin "$raiz/usr/lib/systemd/user/aesy.service" <<<"$(sed 's|%h/.local/bin|/usr/bin|g' daemon/aesy.service)"
licencias=$raiz/usr/share/licenses/aesy
install -D -m 644 LICENSE "$licencias/LICENSE"
install -m 644 "$arma/OFL.txt" "$licencias/Rubik-OFL.txt"
blood=$(dirname -- "$(readlink -f -- "$(command -v blood)")")
cat "$blood/LICENSE" "$blood/THIRD-PARTY-NOTICES.md" "$blood/UNICODE-LICENSE.txt" | install -m 644 /dev/stdin "$licencias/Blood.txt"
# La biblioteca gráfica lleva adentro todo lo que se compiló con ella.
{
    cat "$wgpu/LICENSE"
    for caja in "${CARGO_HOME:-$HOME/.cargo}"/registry/src/*/*/; do
        for l in "$caja"{LICENSE-MIT,LICENSE.MIT,LICENSE-MIT.md,LICENSE,LICENSE.md,LICENSE.txt,LICENSE-ZLIB,LICENSE-APACHE}; do
            [[ -f $l ]] && { printf '\n=== %s\n\n' "$(basename -- "$caja")"; cat "$l"; break; }
        done
    done
} | install -m 644 /dev/stdin "$licencias/wgpu-native.txt"
echo "Listo: $raiz"
