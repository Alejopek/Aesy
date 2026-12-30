# Prueba C · Android arm64

El servicio es dueño del socket y del hilo. La interfaz solo llama a `start`, `stop`
y `status` del módulo Expo local. El servicio no necesita React ni una actividad
abierta. Usa `connectedDevice` con `CHANGE_NETWORK_STATE` como requisito del tipo,
sin cambiar la red. Pide un bloqueo parcial de CPU durante un máximo de
40 minutos. Consume batería y HyperOS puede suspenderlo al congelar la app. No enciende la pantalla ni
solicita excepciones de Doze. Si HyperOS mata el proceso, no se reinicia solo.

## Compilar e instalar

Desde `spikes/c-android/`, con el SDK 37, Build Tools 37.0.0, NDK 27.1.12297006,
CMake 3.22.1 y JDK 17 ya instalados en las rutas de `release.sh`:

```sh
export PATH="$HOME/.blood/toolchains/v0.0.26:$HOME/Android/Sdk/platform-tools:$PATH"
npm ci --no-audit --no-fund
(cd core && blood --json check && blood test && blood test --release)
npx blood-native test
python3 -I servidor_test.py -v
./release.sh
adb install -r android/app/build/outputs/apk/release/app-release.apk
adb shell pm grant dev.aesy.spike android.permission.POST_NOTIFICATIONS
adb shell am start -W -n dev.aesy.spike/.MainActivity
```

`release.sh` genera primero `libheartbeat.so` en el módulo local. Expo prepara
`android/` y Gradle arma un release con la firma de prueba del template, solo para
arm64-v8a y con destino API 36. Blood Native genera un workspace que solo declara
la interfaz y su runtime. El workspace de `core/` lo mantiene independiente.
El script `sdk.gradle` fuerza Build Tools 37.0.0 en las bibliotecas que heredaban
36.0.0 de Gradle. No se descargan componentes del SDK.

## Medir

En la PC, usar la IPv4 de su interfaz Wi-Fi y un CSV nuevo en cada corrida.

```sh
ip -4 -br addr show dev wlo1
python3 -I servidor.py 192.168.1.20 prueba.csv
```

En Aesy C, verificar la IP precargada, tocar **Iniciar** y esperar **Conectado**.
Para cambiar de PC, tocar **Detener** antes de volver a iniciar.

### Tres minutos con USB

En otra terminal, localizar la tarea de la app. Obtener el UID de este usuario
y anotar el comienzo para filtrar luego los dos tags de HyperOS.

```sh
pid=$(adb shell pidof -s dev.aesy.spike)
uid=$(adb shell pm list packages -U --user 0 dev.aesy.spike | sed -n 's/^package:dev\.aesy\.spike uid:\([0-9]*\).*/\1/p')
inicio=$(date +%s)
adb shell am stack list | grep -F dev.aesy.spike
adb shell dumpsys activity activities | grep -F dev.aesy.spike
```

Verificar que el ID corresponda únicamente a Aesy C (`sz=1`, raíz y tope
`dev.aesy.spike/.MainActivity`). Si hay dudas, parar. Sustituir ID por el valor
actual. Nunca reutilizar el ID de una corrida anterior.

```sh
adb shell am stack remove ID
adb logcat -d -v epoch --pid="$pid" -s AesyPulse:I
```

Medir al menos 180 s desde `onTaskRemoved`. Si no aparece, la prueba queda sin
verificar. Android quita la tarea por ID. El gesto de HyperOS puede además matar
el proceso y se prueba aparte. Terminar con Ctrl+C en el servidor y reabrir la
app para tocar **Detener**. Para la evidencia, antes de reabrir guardar solo las
líneas de los dos tags que contengan el UID verificado de Aesy. Si el UID está
vacío o no coincide con la app, parar. No almacenar el registro completo.

```sh
adb logcat -d -b main -b system -v epoch -s PowerManagerServiceImpl:V GreezeManager:V |
  awk -v inicio="$inicio" -v uid="$uid" 'uid ~ /^[0-9]+$/ && $1+0 >= inicio && tolower($0) ~ ("uid[ :=]+" uid "([^0-9]|$)")' > greeze.txt
```

El reloj del móvil puede diferir del de la PC. Contrastar las marcas con
`onTaskRemoved` y las filas de la misma corrida. Contar cada bloqueo deshabilitado
por `greeze` una sola vez y cada `THAW` con motivo `PACKET` como una reactivación.

### Treinta minutos sin cable, con el gesto real

1. Con el cable puesto, abrir Aesy C y tocar **Detener** si quedó activa.
   Esperar **Detenido** para que el próximo inicio renueve el bloqueo de CPU.
2. En la PC, comprobar la IPv4 de Wi-Fi y ejecutar
   `python3 -I servidor.py 192.168.1.20 larga.csv` con la dirección actual.
   En otra terminal ejecutar `tail -f larga.csv`. Mantener la PC despierta.
3. En el Redmi, verificar la IP, tocar **Iniciar**, esperar **Conectado** y
   comprobar al menos dos latidos en la PC. Anotar el PID con
   `adb shell pidof -s dev.aesy.spike`.
4. Desconectar el USB, deslizar solo Aesy C fuera de recientes y apagar la
   pantalla. No cambiar ajustes. En la PC anotar el comienzo con `date -u -Ins`.
   Dejar el teléfono así durante 30 minutos completos. Esperar un latido
   posterior al final del intervalo o registrar la falta de respuesta.
5. Anotar el final con `date -u -Ins`. Antes de abrir la app, reconectar el cable
   y repetir `adb shell pidof -s dev.aesy.spike`. Consultar el PID original con
   `adb logcat -d -v epoch --pid=PID_ORIGINAL -s AesyPulse:I`. Si el registro rotó,
   puede faltar el evento. Cerrar el servidor con Ctrl+C para incluir el silencio
   final en el máximo. Reabrir Aesy C, comprobar su estado y tocar **Detener**.

Si dejan de llegar latidos, buscar `silencio`, `desconexión` y `reconexión`.
Un PID ausente o distinto antes de reabrir indica que terminó el proceso original.
Si al abrir figura **Detenido**, el servicio tampoco sigue activo. Es compatible
con una terminación por HyperOS, pero por sí solo no identifica la causa. Si el
PID se conserva y hay reconexión, informar el corte y su duración. Un hueco del
CSV por sí solo no distingue suspensión, red caída y muerte del proceso.

El CSV usa UTC para las marcas y el reloj monótono de la PC para los intervalos.
Los huecos miden el tiempo desde el último latido, incluso entre conexiones y
hasta el fin manual si el teléfono deja de enviar. La primera conexión válida
no cuenta como reconexión. Un solo cliente, sin autenticación ni TLS, en una red
de prueba. La PC envía un byte `P` en TCP 41716 al aceptar y cada 5 s desde el
envío anterior. El teléfono responde con un byte `H`. Cada fila `latido` incluye
`p_utc`, la hora de envío, y `demora_ms`, la ida y vuelta medida con reloj monótono.
Incluye red y procesamiento además del eventual descongelado. En `fin` aparecen
p50, p95 y máximo de las respuestas válidas (rango más próximo, sin interpolar).
Se guardan hasta 4096 muestras por ejecución. Sin respuestas los tres campos
quedan vacíos.

## Qué mide cada parte

- Blood solo ordena responder al recibir una `P` válida. Corta a los 15000 ms sin
  pedidos o ante una ráfaga y pide reconectar tras 2000 ms. Kotlin bloquea en
  `Selector.select` hasta que haya datos o venza el plazo exportado por el núcleo.
- JNI usa solo escalares. `open`, `step` y `close` corren en un mismo hilo por el
  handle de `std.hot`. Cero indica error, los negativos son acciones y un valor
  positivo es la demora de reconexión en ms. No se desreferencian punteros JNI.
- LI-2, LI-3 y LI-5 se prueban también en `servidor_test.py`. El servidor deja
  una sola `P` pendiente y limita cada intercambio a 5 s. Cierra ante un byte
  inválido, una respuesta sin pedido o dos respuestas a menos de 500 ms. Espera
  500 ms antes de aceptar otra conexión.
- LO-4 se puede verificar en el manifiesto del APK. El servicio no se exporta.
