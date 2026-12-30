#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
# release.sh [OPCIONES DE GRADLE]
export PATH="$HOME/.blood/toolchains/v0.0.26:$PATH"
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk ANDROID_HOME="$HOME/Android/Sdk"
export ANDROID_NDK_HOME="$ANDROID_HOME/ndk/27.1.12297006"
export EXPO_NO_TELEMETRY=1 CI=1 NODE_ENV=production

out="$PWD/modules/aesy/android/src/main/jniLibs/arm64-v8a"
mkdir -p "$out"
rm -f workspace.blood
bash compartir.sh
(cd bridge && blood build . --emit cdylib --target android-arm64 -o "$out/libaesy.so")
sonidos="$PWD/modules/aesy/android/src/main/assets/aesy"
mkdir -p "$sonidos"
(cd .. && blood run sound/wav -- "$sonidos")
npx expo prebuild -p android --no-install --no-clean
cd android
./gradlew -I ../sdk.gradle --no-daemon --no-parallel -Dorg.gradle.workers.max=4 -Dorg.gradle.jvmargs=-Xmx3g \
  -Pandroid.builder.sdkDownload=false -Pandroid.targetSdkVersion=36 \
  -Pkotlin.compiler.execution.strategy=in-process "$@" \
  :app:createBundleReleaseJsAndAssets --rerun :app:assembleRelease

# Gradle no sabe que el JavaScript depende de los .blood (blood-bugs/002). Si las dos mitades salen de código
# distinto, la app abre en blanco.
cd ../.blood-native
hash=$(rg -o '[0-9a-f]{16}' app.release.js)
rg -qa "$hash" android/arm64-v8a/libbloodapp.so || { echo "El JavaScript y la biblioteca nativa no son del mismo código" >&2; exit 1; }
