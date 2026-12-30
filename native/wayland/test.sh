#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "$0")"
unset WAYLAND_SOCKET WAYLAND_DEBUG WAYLAND_DISPLAY
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
export XDG_RUNTIME_DIR="$tmp" WAYLAND_DISPLAY=aesy-test
flags=(-std=c23 -Wall -Wextra -Wshadow -Wconversion -Werror -O2 -g -fsanitize=address,undefined
       -fno-sanitize-recover=all -fno-omit-frame-pointer)
/usr/lib/llvm22/bin/clang "${flags[@]}" aesy_wayland.c keyboard.c clipboard.c generated/*.c \
    test.c -lwayland-client -lwayland-server -lxkbcommon -lm -o "$tmp/test"
timeout 30 "$tmp/test" 2>"$tmp/stderr" || { cat "$tmp/stderr" >&2; exit 1; }
[[ ! -s "$tmp/stderr" ]] || { echo "RE-1: stderr inesperado" >&2; exit 1; }
echo "OK RE-1 stderr vacío"
