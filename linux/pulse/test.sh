#!/usr/bin/env bash
set -euo pipefail

export PATH="$HOME/.blood/toolchains/v0.0.26:$PATH"
export BLOOD_CC="${BLOOD_CC:-/usr/lib/llvm22/bin/clang}"

HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
SOCK="${XDG_RUNTIME_DIR:-}/pulse/native"

if [[ -z "${XDG_RUNTIME_DIR:-}" || ! -S "$SOCK" ]]; then
    echo "OMITIDO: no existe socket en ${SOCK:-<XDG_RUNTIME_DIR vacio>}"
    exit 0
fi

PROBE_OUT="$(blood run --read-only-store "$HERE/probe")"
echo "Salidas leidas por aesy.pulse:"
echo "$PROBE_OUT"

if ! command -v pactl >/dev/null 2>&1; then
    echo "OMITIDO comparacion: pactl no esta instalado"
    exit 0
fi

PACTL_JSON="$(pactl -f json list sinks)"
PACTL_DEFAULT="$(pactl get-default-sink 2>/dev/null || true)"

python3 - "$PROBE_OUT" "$PACTL_JSON" "$PACTL_DEFAULT" <<'PY'
import json, sys

probe_lines = [ln for ln in sys.argv[1].splitlines() if ln.strip().startswith("{")]
probe = [json.loads(ln) for ln in probe_lines]
pactl = json.loads(sys.argv[2])
pactl_default = sys.argv[3].strip()

want = sorted([
    {
        "index": s["index"],
        "name": s["name"],
        "volume": max((int(v["value"]) for v in s.get("volume", {}).values()), default=0),
        "muted": bool(s.get("mute", False)),
        "is_default": (s["name"] == pactl_default) if pactl_default else False,
    }
    for s in pactl
], key=lambda x: x["index"])

if len(probe) != len(want):
    print(f"FALLO: cantidad distinta: aesy.pulse={len(probe)} pactl={len(want)}", file=sys.stderr)
    sys.exit(1)

for a, b in zip(probe, want):
    if a != b:
        print(f"FALLO: diferencia en salida:\n  aesy.pulse: {a}\n  pactl:      {b}", file=sys.stderr)
        sys.exit(1)

print(f"OK: {len(probe)} salida(s) coinciden exactamente con pactl -f json list sinks")
PY
