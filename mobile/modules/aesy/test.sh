#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "$0")"

export PATH="/usr/lib/jvm/java-17-openjdk/bin:$HOME/.blood/toolchains/v0.0.26:$PATH"
export BLOOD_CC=/usr/lib/llvm22/bin/clang

KOTLIN_STD=$(find "$HOME/.gradle/caches" -name 'kotlin-stdlib-2.2.20.jar' | head -n 1)
KOTLIN_COMP=$(find "$HOME/.gradle/caches" -name 'kotlin-compiler-embeddable-2.2.10.jar' | head -n 1)
KOTLIN_SCRIPT=$(find "$HOME/.gradle/caches" -name 'kotlin-script-runtime-*.jar' | head -n 1 || true)
TROVE=$(find "$HOME/.gradle/caches" -name 'trove4j-*.jar' | head -n 1 || true)
COROUTINES=$(find "$HOME/.gradle/caches" -name 'kotlinx-coroutines-core-jvm-*.jar' | head -n 1 || true)
OKHTTP=$(find "$HOME/.gradle/caches" -name 'okhttp-4.12.0.jar' | head -n 1)
OKIO=$(find "$HOME/.gradle/caches" -name 'okio-jvm-3.6.0.jar' | head -n 1)
ANNOTATIONS=$(find "$HOME/.gradle/caches" -name 'annotations-*.jar' | head -n 1 || true)

if [[ -z "$KOTLIN_STD" || -z "$KOTLIN_COMP" || -z "$OKHTTP" || -z "$OKIO" ]]; then
  echo "Faltan jars de Kotlin o de OkHttp en ~/.gradle/caches" >&2
  exit 1
fi

CP_COMP="$KOTLIN_COMP:$KOTLIN_STD"
[[ -n "$KOTLIN_SCRIPT" ]] && CP_COMP="$CP_COMP:$KOTLIN_SCRIPT"
[[ -n "$TROVE" ]] && CP_COMP="$CP_COMP:$TROVE"
[[ -n "$COROUTINES" ]] && CP_COMP="$CP_COMP:$COROUTINES"
[[ -n "$ANNOTATIONS" ]] && CP_COMP="$CP_COMP:$ANNOTATIONS"

tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT

rm -f ../../workspace.blood
(cd ../../bridge && blood build . --emit cdylib -o "$tmp/libaesy.so" >/dev/null)

SOURCES=(
  android/src/main/java/dev/aesy/Core.kt
  android/src/main/java/dev/aesy/Json.kt
  android/src/main/java/dev/aesy/SnapshotState.kt
  android/src/main/java/dev/aesy/PluginContracts.kt
  android/src/main/java/dev/aesy/Identity.kt
  android/src/main/java/dev/aesy/Tls.kt
  android/src/main/java/dev/aesy/Transport.kt
  android/src/main/java/dev/aesy/Engine.kt
  android/src/main/java/dev/aesy/FilesCore.kt
  android/src/main/java/dev/aesy/NotificationPolicy.kt
  android/src/main/java/dev/aesy/PairingBell.kt
  android/src/main/java/dev/aesy/MediaPolicy.kt
  android/src/main/java/dev/aesy/RingVolumePolicy.kt
  android/src/main/java/dev/aesy/RemotePlayers.kt
  android/src/main/java/dev/aesy/PictureMemory.kt
  android/src/main/java/dev/aesy/WebCovers.kt
  android/src/main/java/dev/aesy/Turn.kt
  android/src/main/java/dev/aesy/ClipboardPolicy.kt
  android/src/test/java/dev/aesy/LoopbackTest.kt
)

java -Xmx512m -cp "$CP_COMP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib \
  -classpath "$KOTLIN_STD:$OKHTTP:$OKIO" \
  -jvm-target 17 \
  -d "$tmp/classes" \
  "${SOURCES[@]}"

java -Xcheck:jni -Xmx128m -cp "$tmp/classes:$KOTLIN_STD:$OKHTTP:$OKIO" dev.aesy.LoopbackTest "$tmp/libaesy.so"
