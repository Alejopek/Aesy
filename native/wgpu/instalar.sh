#!/usr/bin/env bash
# Compila wgpu-native v29.0.1.1 para la ventana y lo deja en ~/.local/wgpu-native. Hace falta cargo y Clang.
# No se usa el que publican: pide de entrada 220 MB de memoria de video, y no hay forma de elegir otra cosa desde afuera.
# Con esta única línea cambiada son 45, con el mismo gasto de CPU y GPU.
# Va solo con Vulkan, que es lo único que Blood usa para dibujar: con OpenGL adentro, abrirla carga los controladores de
# todas las marcas instaladas (NVIDIA, LLVM) y son 25 MB más.
set -euo pipefail
cd -- "$(dirname -- "$0")"
destino=$HOME/.local/wgpu-native
arma=$(mktemp -d "${TMPDIR:-/var/tmp}/wgpu.XXXXXX")
trap 'rm -rf -- "$arma"' EXIT
bajar() { curl -fsSL --proto =https --max-time 120 -o "$arma/$1" "$3"; sha256sum -c --quiet <<<"$2  $arma/$1"; }
bajar fuente.tgz 6008651e1d10022d4ded15b69405b4ba88577be5d623938ba98ad241b2cbf818 \
    https://github.com/gfx-rs/wgpu-native/archive/refs/tags/v29.0.1.1.tar.gz
bajar webgpu.h a483031c3fed05ea5dd1c74082a71676c46c5b2b820ccca10da515c033efc997 \
    https://raw.githubusercontent.com/webgpu-native/webgpu-headers/673658bc2bd70ec39fc55ebe6bb0173cf6d0a603/webgpu.h
mkdir "$arma/fuente"
tar xzf "$arma/fuente.tgz" -C "$arma/fuente" --strip-components=1
install -D -m 644 "$arma/webgpu.h" "$arma/fuente/ffi/webgpu-headers/webgpu.h"
patch -d "$arma/fuente" -p1 <<'PARCHE'
--- a/src/conv.rs
+++ b/src/conv.rs
@@ -495 +495 @@
-            memory_hints: Default::default(),
+            memory_hints: wgt::MemoryHints::MemoryUsage,
PARCHE
# La versión de Rust que fija el proyecto es la mínima; con esto `rustup` no descarga otra.
rm -f -- "$arma/fuente/rust-toolchain.toml"
(cd "$arma/fuente" && CARGO_TARGET_DIR="$arma/target" cargo build --release --locked --no-default-features --features wgsl,vulkan)
# Se copia al lado y se cambia de una vez: si se corta o no hay lugar, queda la que estaba.
poner() { install -D -m "$1" -- "$2" "$3.nuevo" && mv -f -- "$3.nuevo" "$3"; }
poner 644 "$arma/webgpu.h" "$destino/include/webgpu/webgpu.h"
poner 644 "$arma/fuente/ffi/wgpu.h" "$destino/include/webgpu/wgpu.h"
cat "$arma"/fuente/LICENSE.* | poner 644 /dev/stdin "$destino/LICENSE"
poner 755 wgpu-clang "$destino/bin/wgpu-clang"
poner 755 "$arma/target/release/libwgpu_native.so" "$destino/lib/libwgpu_native.so"
# Con qué receta se hizo: `paquetes/compilar.sh` la rehace si esta cambió.
sha256sum instalar.sh | poner 644 /dev/stdin "$destino/receta"
