#!/usr/bin/env bash
set -euo pipefail

export PATH="$HOME/.blood/toolchains/v0.0.26:$PATH"
export BLOOD_CC=/usr/lib/llvm22/bin/clang

DIR="$(cd "$(dirname "$0")" && pwd)"
TMP="$(mktemp -d)"
PID=""
cleanup() {
    if [[ -n "$PID" ]]; then
        kill "$PID" 2>/dev/null || true
        wait "$PID" 2>/dev/null || true
    fi
    rm -rf "$TMP"
}
trap cleanup EXIT

SOCK="$TMP/bus"
CONF="$TMP/dbus.conf"
cat >"$CONF" <<EOF
<!DOCTYPE busconfig PUBLIC "-//freedesktop//DTD D-BUS Bus Configuration 1.0//EN"
 "http://www.freedesktop.org/standards/dbus/1.0/busconfig.dtd">
<busconfig>
  <type>session</type>
  <listen>unix:path=$SOCK</listen>
  <auth>EXTERNAL</auth>
  <policy context="default">
    <allow send_destination="*"/>
    <allow receive_sender="*"/>
    <allow own="*"/>
    <allow send_type="method_call"/>
    <allow send_type="method_return"/>
    <allow send_type="error"/>
    <allow send_type="signal"/>
  </policy>
</busconfig>
EOF

dbus-daemon --config-file="$CONF" --nofork --nopidfile &
PID=$!

for _ in $(seq 1 50); do
    [[ -S "$SOCK" ]] && break
    sleep 0.05
done
[[ -S "$SOCK" ]]

UID_NUM="$(id -u)"
timeout 15 blood run "$DIR/probe" -- "$SOCK" "$UID_NUM"
