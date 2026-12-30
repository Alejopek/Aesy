#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "$0")"
mkdir -p generated
for xml in protocols/*.xml; do
    base="generated/$(basename "$xml" .xml)"
    wayland-scanner client-header "$xml" "$base-client.h"
    wayland-scanner server-header "$xml" "$base-server.h"
    wayland-scanner private-code "$xml" "$base.c"
    sed -i 's/[[:blank:]]*$//; ${/^$/d;}' "$base-client.h" "$base-server.h" "$base.c"
done
