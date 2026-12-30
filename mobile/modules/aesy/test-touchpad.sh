#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "$0")"

KOTLIN_STD=$(find "$HOME/.gradle/caches" -name 'kotlin-stdlib-2.2.20.jar' | head -n 1)
KOTLIN_COMP=$(find "$HOME/.gradle/caches" -name 'kotlin-compiler-embeddable-2.2.10.jar' | head -n 1)
KOTLIN_SCRIPT=$(find "$HOME/.gradle/caches" -name 'kotlin-script-runtime-*.jar' | head -n 1 || true)
TROVE=$(find "$HOME/.gradle/caches" -name 'trove4j-*.jar' | head -n 1 || true)
COROUTINES=$(find "$HOME/.gradle/caches" -name 'kotlinx-coroutines-core-jvm-*.jar' | head -n 1 || true)
ANNOTATIONS=$(find "$HOME/.gradle/caches" -name 'annotations-*.jar' | head -n 1 || true)
if [[ -z "$KOTLIN_STD" || -z "$KOTLIN_COMP" ]]; then
  echo "Faltan jars de Kotlin en ~/.gradle/caches" >&2
  exit 1
fi
CP_COMP="$KOTLIN_COMP:$KOTLIN_STD"
[[ -n "$KOTLIN_SCRIPT" ]] && CP_COMP="$CP_COMP:$KOTLIN_SCRIPT"
[[ -n "$TROVE" ]] && CP_COMP="$CP_COMP:$TROVE"
[[ -n "$COROUTINES" ]] && CP_COMP="$CP_COMP:$COROUTINES"
[[ -n "$ANNOTATIONS" ]] && CP_COMP="$CP_COMP:$ANNOTATIONS"
tmp=$(mktemp -d)
trap 'rm -rf -- "$tmp"' EXIT
java -Xmx512m -cp "$CP_COMP" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler \
  -no-stdlib -classpath "$KOTLIN_STD" -jvm-target 17 -d "$tmp/classes" \
  android/src/main/java/dev/aesy/TouchpadGestures.kt \
  android/src/test/java/dev/aesy/TouchpadTest.kt
java -Xmx128m -cp "$tmp/classes:$KOTLIN_STD" dev.aesy.TouchpadTest
