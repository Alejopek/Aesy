#!/usr/bin/env bash
set -euo pipefail

export PATH="$HOME/.blood/toolchains/v0.0.26:$PATH"
export BLOOD_CC="${BLOOD_CC:-/usr/lib/llvm22/bin/clang}"

DIR="$(cd "$(dirname "$0")" && pwd)"
TMP="$(mktemp -d)"
BUS_PID=""
FAKE_PID=""
cleanup() {
    if [[ -n "$FAKE_PID" ]]; then
        kill "$FAKE_PID" 2>/dev/null || true
        wait "$FAKE_PID" 2>/dev/null || true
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

# Compilamos la sonda una vez antes de lanzar los dos procesos.
blood build "$DIR/probe" -o "$TMP/mpris-probe"

timeout 5 "$TMP/mpris-probe" fake-player "$SOCK" "$UID_NUM" >"$TMP/fake.out" 2>"$TMP/fake.err" &
FAKE_PID=$!

# Esperamos a que el reproductor falso haya pedido el nombre antes de lanzar el cliente.
for _ in $(seq 1 50); do
    grep -q "fake: ready" "$TMP/fake.err" 2>/dev/null && break
    sleep 0.05
done

CLIENT_OUT="$(timeout 5 "$TMP/mpris-probe" client "$SOCK" "$UID_NUM" 2>"$TMP/client.err")" || {
    echo "fake.err:"; cat "$TMP/fake.err"
    echo "fake.out:"; cat "$TMP/fake.out"
    echo "client.err:"; cat "$TMP/client.err"
    exit 1
}
wait "$FAKE_PID"
FAKE_OUT="$(cat "$TMP/fake.out")"

echo "fake-player: $FAKE_OUT"
echo "client:      $CLIENT_OUT"
[[ "$FAKE_OUT" == "FAKE_OK" && "$CLIENT_OUT" == "CLIENT_OK" ]]
echo "OK: aesy.mpris probo descubrimiento, metadatos, Pause y Volume contra un reproductor falso en dbus-daemon privado"
