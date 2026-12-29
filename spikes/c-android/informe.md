# Prueba C en el Redmi · 29 de diciembre de 2026

## Primera versión · Compilación y controles

Los [comandos para reproducir](README.md) usan el lockfile de npm. La instalación
inicial fue `npm install --no-audit --no-fund` (485 paquetes). Se usaron Blood
0.0.26, Blood Native 0.2.2 y Expo 58.1.5. El primer `assembleRelease` falló con
`Failed to find Build Tools revision 36.0.0`. La segunda compilación usó el
`sdk.gradle` local y el SDK existente. Se limitaron los workers de Gradle a 4 y
el heap a 3 GiB. El script también desactiva el paralelismo entre proyectos para
evitar el pico de las tres instancias de Ninja observadas durante esa compilación.
Con las variables de `release.sh`, estos fueron los comandos de la compilación
medida, antes de agregar `--no-clean` y `--no-parallel`.

```sh
out="$PWD/modules/heartbeat/android/src/main/jniLibs/arm64-v8a"
mkdir -p "$out"
(cd core && blood build --emit cdylib --target android-arm64 -o "$out/libheartbeat.so")
npx expo prebuild -p android --no-install
(cd android && ./gradlew -I ../sdk.gradle --no-daemon -Dorg.gradle.workers.max=4 -Dorg.gradle.jvmargs=-Xmx3g \
  -Pandroid.builder.sdkDownload=false -Pandroid.targetSdkVersion=36 \
  -Pkotlin.compiler.execution.strategy=in-process :app:assembleRelease)
```

```text
blood test / blood test --release / blood test --asan (core, cada uno)
ok listed=0 picked=4 executed=4 passed=4 failed=0 skipped=0 refused=0
npx blood-native test
1 passed
BUILD SUCCESSFUL in 6m 56s
468 actionable tasks: 440 executed, 28 up-to-date
adb install -r android/app/build/outputs/apk/release/app-release.apk
Performing Streamed Install
Success
adb shell am start -W -n dev.aesy.spike/.MainActivity
Status: ok
Activity: dev.aesy.spike/.MainActivity
WaitTime: 1197
```

| Artefacto | Bytes |
| --- | ---: |
| APK, firma de prueba v2, API objetivo 36, solo arm64-v8a | 29 568 284 |
| libheartbeat.so antes de empaquetar | 98 976 |
| libheartbeat.so en el APK | 98 968 |
| libbloodapp.so en el APK | 363 224 |
| libbloodnative.so en el APK | 6 168 |

Blood permitió exportar los tres símbolos JNI sin C ni `pkg/jni`. El punto
delicado fue conservar el handle en un único hilo y reservar el cero para errores.
En Linux se probaron 500 ciclos de la ABI, rechazo desde un segundo hilo y JNI
con JDK 17. Clang 23.1.4 local advirtió sobre un problema conocido de vectorización
con optimización. No observé fallos ni identifiqué un bug nuevo del compilador.

En Blood Native hubo que separar los workspaces, fijar el compilador y renovar la
clave de la llamada declarativa para volver a leer el estado. El host entrega las
respuestas de texto sin comillas JSON. La prueba de interfaz verificó el envío
de la IP, la actualización del estado y la orden de detener. En loopback, el
núcleo de Linux y el servidor intercambiaron cinco latidos con una reconexión
inducida y un hueco máximo de 5011 ms. El servidor cerró ante tráfico inválido
o demasiado rápido (LI-5 y LI-3).

## Primera versión · El teléfono inicia el latido

La app obtuvo permiso de notificaciones. Logcat del PID 21081 confirmó la carga
de `libheartbeat.so`. Se usó `python3 -I servidor.py 192.168.1.56 corta.csv`.
La tarea 421 tenía una sola actividad (`sz=1`, raíz y tope de Aesy C).
Se ejecutó `adb shell am stack remove 421` entre las 22:52:02.603 y las
22:52:02.767 UTC de la PC. El reloj del teléfono dio la siguiente marca.

```text
1798584722.255 21081 21081 I AesyPulse: onTaskRemoved
```

El [CSV de la corrida](evidencia/corta.csv) registra 32 latidos en total, 21
después de la quita. El último llegó a las 22:54:03.263 UTC, 120,496 s después
de que terminó el comando de Android. El PID seguía siendo 21081. El servidor
terminó con `Reconexiones 1 | Hueco máximo 22042 ms`.

**El servicio sobrevivió, pero la conexión se interrumpió.** Tras el latido
de las 22:52:25.988 UTC, el servidor agotó su espera de 20 s y cerró el socket
a las 22:52:46.007. Recibió un nuevo latido a las 22:52:48.030, 2,023 s después
del cierre. El [registro del sistema para el UID 10526](evidencia/greeze-original.txt)
muestra una congelación y una reactivación por paquete. A las 19:52:27.484 locales,
25,229 s después de quitar la tarea, HyperOS suspendió el bloqueo parcial de CPU
de Aesy por `greeze`. A las 19:52:45.513 registró `THAW` por `PACKET` y rehabilitó
el bloqueo. Fueron 18,029 s congelado. Los tiempos concuerdan con la llegada del
cierre TCP de la PC. Mientras estuvo congelado, el teléfono no pudo mandar el
latido por su cuenta.

Esta medición cubre la quita de tarea por Android con USB, sin controlar el estado
de la pantalla. Quedan pendientes el gesto de HyperOS, que también puede matar el
proceso, los 30 minutos sin cable con pantalla apagada y la revisión independiente.
No se midió consumo de batería ni se modificó la configuración del Redmi.

## Segunda versión · La PC inicia el latido

El servicio conserva las mismas condiciones de primer plano y bloqueo parcial.
Ahora Blood espera la primera `P`, ordena contestar `H` por cada pedido válido,
corta a los 15 s de silencio y pide reconectar en 2 s. El selector del hilo Kotlin
espera datos o el vencimiento indicado por Blood. El teléfono no origina latidos.
El servidor admite una sola petición pendiente y deja de esperar la respuesta a
los 5 s. Todos los tiempos de ida y vuelta los calcula la PC con su reloj monótono.

Se ejecutaron `./release.sh`, los comandos de instalación y arranque del
[README](README.md) y `python3 -I servidor.py 192.168.1.56 pc.csv`. Se verificó
la firma del APK con `apksigner verify`. El APK mide 29 568 284 bytes.
`libheartbeat.so` mide 99 680 bytes antes de empaquetar y 99 672 bytes dentro
del APK. La compilación usó cuatro workers como máximo y un heap de 3 GiB.

```text
blood test / blood test --release / blood test --asan (core, cada uno)
ok listed=0 picked=6 executed=6 passed=6 failed=0 skipped=0 refused=0
npx blood-native test
1 passed
python3 -I servidor_test.py -v
Ran 2 tests in 11.862s
OK
BUILD SUCCESSFUL in 2m 59s
468 actionable tasks: 40 executed, 428 up-to-date
adb install -r android/app/build/outputs/apk/release/app-release.apk
Performing Streamed Install
Success
adb shell am start -W -n dev.aesy.spike/.MainActivity
Status: ok
Activity: dev.aesy.spike/.MainActivity
WaitTime: 543
```

El Redmi mantuvo el UID 10526. La tarea 424 contenía únicamente
`dev.aesy.spike/.MainActivity` (`sz=1`, raíz y tope verificados). Después de tres
respuestas iniciales se ejecutó `adb shell am stack remove 424` entre las
23:00:50.953 y las 23:00:51.033 UTC de la PC. Logcat de la app confirmó el evento.

```text
1798585250.544 28607 28607 I AesyPulse: onTaskRemoved
```

**La conexión siguió abierta durante los tres minutos.** En el [CSV](evidencia/pc.csv)
hay 36 respuestas en los primeros 180 s después de la quita y una más a los
184,849 s de finalizar el comando. Se conservó el PID 28607. El resumen del
servidor incluye además las tres respuestas previas a quitar la tarea.

| Intervalo | Respuestas | p50 (ms) | p95 (ms) | Máximo (ms) |
| --- | ---: | ---: | ---: | ---: |
| Primeros 180 s desde la quita | 36 | 5,354 | 50,591 | 66,955 |
| Corrida completa | 40 | 5,354 | 50,591 | 68,198 |

```text
Reconexiones 0 | Hueco máximo 5067 ms
40 respuestas | p50 5.354 ms | p95 50.591 ms | máximo 68.198 ms
```

El [registro filtrado del UID 10526](evidencia/greeze-pc.txt) muestra **una
congelación y una reactivación por paquete**. En el reloj del teléfono,
`PowerManagerServiceImpl` deshabilitó el bloqueo de Aesy por `greeze` 175,305 s
después de `onTaskRemoved`. A los 179,774 s, `GreezeManager` registró
`THAW ... reason : PACKET`. Transcurrieron 4,469 s congelado. Un milisegundo
después se rehabilitó el bloqueo, sin cambiar el PID.

Por su posición respecto de la quita, la consulta que coincide con ese despertar
es la de las 23:03:50.813 UTC de la PC. La respuesta llegó a las 23:03:50.830
y tardó **16,617 ms** de ida y vuelta. El máximo de 68,198 ms corresponde al
pedido siguiente. Los relojes del teléfono y la PC difieren aproximadamente
medio segundo. Esta asociación es temporal y la demora incluye la red. Una
sola reactivación no permite aislar el costo de descongelar el proceso.

Se usó USB y se quitó la tarea por ID. No se cambió ningún ajuste ni se pidió
una excepción de batería. Se detuvieron el servidor y el servicio al terminar.
La prueba larga con el gesto real, pantalla apagada y sin cable queda pendiente.

## Prueba larga: 30 minutos con la pantalla apagada

Sin cable, con el gesto real de recientes hecho por Ale y sin tocar ningún ajuste de batería.

| Dato | Valor | Evidencia |
|---|---:|---|
| Pantalla apagada, seguida | 32,1 min (20:09:37 a 20:41:43) | `evidencia/pantalla-larga.txt` |
| Latidos en ese lapso | 386 | `evidencia/larga.csv` |
| Cortes y reconexiones en ese lapso | 0 | `evidencia/larga.csv` |
| Hueco máximo entre latidos | 5,61 s, con uno cada 5 s | `evidencia/larga.csv` |
| Demora de respuesta p50 / p95 / p99 | 77 / 234 / 292 ms | `evidencia/larga.csv` |
| Demora máxima | 2683 ms, el primer latido después de apagar | `evidencia/larga.csv` |
| Proceso antes y después | el mismo, PID 28607 | registro de la corrida |

**Qué pasó antes.** Entre las 20:09:09 y las 20:09:25 hubo dos cortes, mientras se quitaba la app de recientes
y se la reiniciaba. El primero fue HyperOS: congeló el proceso a las 20:09:07 y lo soltó por `PACKET` a las
20:09:13, unos 4,5 s después de mandado el latido. La PC espera 5 s y cortó. El plazo de la PC es corto.

**Qué muestra el registro.** Los congelamientos observados fueron con la pantalla **encendida**, al salir de la
app. Con la pantalla apagada no apareció ninguno.

**Qué no se probó.** Media hora usando otras apps con la pantalla encendida, que es donde HyperOS congela. El
consumo de batería con el bloqueo de CPU. Qué demora un aviso que nace en el teléfono si está congelado. Otro
teléfono. El último renglón del CSV es la detención manual del servicio.
