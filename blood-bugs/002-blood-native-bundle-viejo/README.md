# Blood Native 0.2.2: cambiar solo `.blood` deja la app en blanco

Con Expo 58.1, React Native 0.88.2 y Gradle 9.4.1, en una app que ya se compiló una vez:

1. Cambiar una línea de cualquier `.blood` de `src/`.
2. `./gradlew :app:assembleRelease`.
3. Instalar y abrir.

`:blood-native:buildBlood` recompila `libbloodapp.so`, pero `:app:createBundleReleaseJsAndAssets` queda
`UP-TO-DATE`: los `.blood` no figuran entre sus entradas. El paquete de JavaScript lleva el hash del código
anterior, `openEngine` compara los dos y lanza *"This bundle carries no JavaScript copy of the Blood code, and
the native library in this app was built from other code"*. Se ve una pantalla en blanco; el texto queda en
`logcat`.

**Solución temporal:** `:app:createBundleReleaseJsAndAssets --rerun :app:assembleRelease`, como en
`mobile/release.sh`.
