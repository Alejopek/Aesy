#!/usr/bin/env bash
# En Arch: con el .tar.gz de `armar.sh`, deja en `build/paquetes/aur` lo que va al repositorio `aesy-bin` del AUR.
set -euo pipefail
cd -- "$(dirname -- "$0")/.."
. paquetes/version.sh
rm -rf -- "$salida/aur"; cp -r paquetes/aur "$salida/aur"
suma=$(sha256sum <"$salida/$nombre.tar.gz" | cut -d ' ' -f 1)
sed -i "s/^pkgver=.*/pkgver=$version/; s/^sha256sums=.*/sha256sums=('$suma')/" "$salida/aur/PKGBUILD"
(cd "$salida/aur" && makepkg --printsrcinfo >.SRCINFO)
echo "Listo: $salida/aur"
