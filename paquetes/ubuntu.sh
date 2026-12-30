#!/usr/bin/env bash
# Prepara un Ubuntu 24.04 descartable (un contenedor) para `compilar.sh` y `armar.sh`. Corre como root ahí adentro, nunca en
# la PC de uno. Aparte hacen falta Rust, con `cargo` en el PATH, y Blood 0.0.26.
set -euo pipefail
. /etc/os-release
[[ $ID-$VERSION_ID == ubuntu-24.04 && $EUID == 0 ]] || { echo "Es para un Ubuntu 24.04 descartable, como root." >&2; exit 1; }
export DEBIAN_FRONTEND=noninteractive
poner() { apt-get install -y --no-install-recommends "$@"; }
apt-get update
poner ca-certificates curl
curl -fsSL --proto =https https://apt.llvm.org/llvm-snapshot.gpg.key -o /etc/apt/trusted.gpg.d/llvm.asc
echo 'deb https://apt.llvm.org/noble/ llvm-toolchain-noble-22 main' >/etc/apt/sources.list.d/llvm.list
apt-get update
poner git clang-22 lld-22 libclang-22-dev libc6-dev pkg-config patch \
    libssl-dev libwayland-dev libxkbcommon-dev libfontconfig-dev libfreetype-dev libharfbuzz-dev libxcb1-dev libxcb-randr0-dev \
    libx11-dev libxcb-shm0-dev \
    dpkg-dev rpm squashfs-tools patchelf file fonttools desktop-file-utils appstream
# Los guiones del repositorio usan la ruta de Arch.
ln -sfn llvm-22 /usr/lib/llvm22
