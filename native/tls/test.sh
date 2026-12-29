#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "$0")"
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
flags=(-std=c23 -Wall -Wextra -Wshadow -Wconversion -Werror -O1 -g
       -fsanitize=address,undefined -fno-sanitize-recover=all -fno-omit-frame-pointer)
clang "${flags[@]}" aesy_tls.c test.c -lssl -lcrypto -o "$tmp/test"
if [[ $# == 0 ]]; then
    (cd "$tmp" && ./test)
    exit
fi
[[ $# == 1 && $1 == --fuzz ]] || { echo "Uso: $0 [--fuzz]" >&2; exit 2; }

for target in tls der; do
    mkdir "$tmp/$target"
    clang "${flags[@]}" -fsanitize=fuzzer "-DFUZZ_${target^^}" aesy_tls.c fuzz.c \
        -lssl -lcrypto -o "$tmp/fuzz-$target"
done
(
    cd "$tmp"
    ./test --seeds
    run_fuzz() {
        "./fuzz-$1" -max_total_time=30 -timeout=5 -max_len=102400 -verbosity=0 \
            -print_final_stats=1 "$1" >"$1.log" 2>&1 || { cat "$1.log" >&2; return 1; }
        echo "OK libFuzzer $1 30 s"
        grep '^stat::' "$1.log"
    }
    run_fuzz tls &
    pid=$!
    status=0
    run_fuzz der || status=1
    wait "$pid" || status=1
    exit "$status"
)
