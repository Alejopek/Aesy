#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "$0")"
export PATH="/usr/lib/jvm/java-17-openjdk/bin:$HOME/.blood/toolchains/v0.0.26:$PATH" BLOOD_CC=/usr/lib/llvm22/bin/clang
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
blood build . --emit cdylib -o "$tmp/libaesy.so" >/dev/null
javac -d "$tmp" jvm/dev/aesy/Core.java
out=$(java -Xcheck:jni -Xmx64m -cp "$tmp" dev.aesy.Core "$tmp/libaesy.so" 2>&1)
echo "$out"
[[ $out == OK* && $out != *WARNING* ]]
