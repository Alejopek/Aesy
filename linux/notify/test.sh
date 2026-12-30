#!/usr/bin/env bash
set -euo pipefail

export PATH="$HOME/.blood/toolchains/v0.0.26:$PATH"
export BLOOD_CC="${BLOOD_CC:-/usr/lib/llvm22/bin/clang}"

DIR="$(cd "$(dirname "$0")" && pwd)"
TMP="$(mktemp -d)"
BUS_PID=""
SRV_PID=""
cleanup() {
    if [[ -n "$SRV_PID" ]]; then
        kill "$SRV_PID" 2>/dev/null || true
        wait "$SRV_PID" 2>/dev/null || true
    fi
    if [[ -n "$BUS_PID" ]]; then
        kill "$BUS_PID" 2>/dev/null || true
        wait "$BUS_PID" 2>/dev/null || true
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
BUS_PID=$!

for _ in $(seq 1 50); do
    [[ -S "$SOCK" ]] && break
    sleep 0.05
done
[[ -S "$SOCK" ]]

UID_NUM="$(id -u)"

blood build "$DIR/probe" -o "$TMP/notify-probe"

timeout 5 "$TMP/notify-probe" server "$SOCK" "$UID_NUM" >"$TMP/server.out" 2>"$TMP/server.err" &
SRV_PID=$!

for _ in $(seq 1 50); do
    grep -q "server: ready" "$TMP/server.err" 2>/dev/null && break
    sleep 0.05
done

CLIENT_OUT="$(timeout 5 "$TMP/notify-probe" client "$SOCK" "$UID_NUM" 2>"$TMP/client.err")" || {
    echo "server.err:"; cat "$TMP/server.err"
    echo "server.out:"; cat "$TMP/server.out"
    echo "client.err:"; cat "$TMP/client.err"
    exit 1
}
wait "$SRV_PID"
SRV_OUT="$(cat "$TMP/server.out")"

echo "server: $SRV_OUT"
echo "client: $CLIENT_OUT"
[[ "$SRV_OUT" == "SERVER_OK" && "$CLIENT_OUT" == "CLIENT_OK" ]]
echo "OK: aesy.notify probo capacidades, Notify, NotificationReplied y CloseNotification en dbus-daemon privado"
