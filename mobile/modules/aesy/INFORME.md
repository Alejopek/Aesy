# Informe · Motor de Android (`dev.aesy`)

## Decisiones

- **Hilo único para `Core`:** `Engine` usa `HandlerThread("aesy-engine")` detrás de la interfaz `EngineScheduler`, de modo que ninguna llamada a `Core.open`/`step`/`close` ocurre fuera de ese hilo y la lógica se puede probar en la JVM sin Android.
- **Identidad en Android Keystore (LO-4):** `KeystoreIdentity` genera un ID hexadecimal de 32 caracteres una vez y una clave EC P-256 no exportable con certificado autofirmado (`CN=<id>, OU=KDE Connect, O=KDE`, vigencia −1 a +10 años). Se declaran los digests `NONE`, `SHA256`, `SHA384` y `SHA512` para cubrir lo que pida Conscrypt en TLS 1.2/1.3. En pruebas JVM la clave se inyecta con `IdentityMaterial` sin salir de `KeystoreIdentity`.
- **TLS mutuo y límites (ID-3, ID-4, LI-1, LI-2):** `Tls.upgrade` habilita solo TLS 1.2/1.3, exige certificado de cliente (`needClientAuth`), desactiva caché de sesiones (`sessionCacheSize = 0`, `sessionTimeout = 1`), fija plazo de 5 s al saludo y compara el certificado hoja byte a byte cuando `pinned` no está vacío (lanzando `PinMismatchException` para enviar `closed` con `pin: true`). `LinkConnection` lee la identidad previa a TLS de a un byte hasta `\n` con tope de 8192 bytes, lee bloques de hasta 16 KiB después de `secured`, corta si la cola de salida supera 4 MiB y espera sobre `queuedBytes` (que baja recién después de escribir) antes de iniciar TLS.
- **Red y descubrimiento:** TCP escucha en el primer puerto libre de 1716 a 1764. UDP escucha en 1716 con `MulticastLock` y tope de 8192 bytes por datagrama. `NetworkRequest.Builder` quita `NOT_VPN` e `INTERNET`, y los anuncios salen por cada red Wi-Fi, Ethernet o VPN usando `network.bindSocket` en un `DatagramSocket` propio. Los bucles de `accept` y UDP esperan 1 s ante errores pasajeros y solo salen cuando el socket se cierra.
- **Guardado, servicio y funciones simples:** `devices.json` se escribe con `AtomicFile` antes de seguir con la próxima acción. `withBackupRules.js` configura `android:allowBackup="false"` y `android:dataExtractionRules="@xml/data_extraction_rules"`. `fatalError` se limpia al arrancar bien y tras un reinicio de Blood se republica `devices`. `blocked` se emite como `{"event":"blocked","id","feature"}`. La notificación de encontrar teléfono enlaza `setContentIntent` y `setDeleteIntent` a `StopAlarmReceiver`. Todos los textos visibles viven en `res/values/strings.xml` y `res/values-es/strings.xml`.
- **Archivos, compartir y texto/enlaces (AR-1..AR-4, EN-1, PE-2):**
  - `FilesCore` separa el transporte TLS, el control de tamaño/SHA-256 (`aesySum`), carpetas (`aesyFolder`) y la verificación de dirección/certificado de la sesión para probarlos en JVM. Al fallar corta el socket con `SO_LINGER=0` (sin `close_notify`).
  - `FilesPlugin` anuncia `aesy.files`, usa `MediaStore.Downloads` en `Download/Aesy/<carpeta>` con `IS_PENDING=1` en API 29+ (directorio de la app en API 28), nunca pisa, envía de a un archivo por equipo desde `ContentResolver` (copiando a caché si no hay tamaño), mantiene `WakeLock` y `WifiLock` de alto rendimiento solo durante transferencias, emite progreso `transfer` cada 100 ms como máximo, soporta `{"do":"cancel","transfer"|"id"}` y corta transferencias al quitar el permiso o desemparejar.
  - `ShareActivity` es exportada para `SEND` y `SEND_MULTIPLE` (`*/*` y `text/plain`), rechaza `file:` y autoridades propias, limita a 1000 elementos, envía directo con un equipo o muestra un diálogo con varios.
  - `TextLinkPlugin` muestra "Copiar" y, solo para `http`/`https`, "Abrir" (EN-1).

## Qué se midió

- **Pruebas JVM + JNI (`mobile/modules/aesy/test.sh`):**
  - `OK EventBuffer (tope y conservacion del ultimo devices)`
  - `OK AR-1 (validacion de carpetas)`
  - `OK EN-1 (validacion de enlaces web)`
  - `OK AR-3 (archivo entero con SHA-256)`
  - `OK AR-3 (byte de mas -> integrity)`
  - `OK AR-3 (byte de menos -> closed)`
  - `OK AR-3 (SHA-256 distinto -> integrity)`
  - `OK cancelado a la mitad`
  - `OK AR-4 (certificado equivocado rechazado)`
  - `OK AR-4 (conexion desde otra direccion rechazada)`
  - `OK LI-1 (linea de identidad > 8192 bytes -> cerrada)`
  - `OK ID-4 (sin certificado de cliente -> rechazado)`
  - `OK LI-2 (saludo TLS sin respuesta -> corte en 5007 ms)`
  - `OK ID-4 / ID-3 (TLS mutuo + pin igual)`
  - `OK ID-3 (pin distinto -> impostor)`
- **Compilación Android (`mobile/release.sh`):** Gradle con 4 workers, `-Xmx3g`, `--no-daemon`, `--no-parallel`:
  - `BUILD SUCCESSFUL in 3m 23s` (468 tareas: 54 ejecutadas, 414 actualizadas).
  - `app-release.apk`: **29 990 239 bytes**.
  - `libaesy.so` (`arm64-v8a`): **466 192 bytes**.

## Qué no se probó

- **En teléfono real:** no se instaló ni ejecutó el APK en el dispositivo. Quedan por comprobar en hardware real:
  - TLS mutuo con clave EC P-256 en Android Keystore bajo Conscrypt.
  - `MediaStore.Downloads` (`IS_PENDING`), `ShareActivity` desde otras apps y notificaciones de progreso con `Cancel`.
  - Alarma de encontrar teléfono bajo No molestar, `BOOT_COMPLETED`, anuncios con `network.bindSocket` en Wi-Fi/VPN/móvil.
  - Interoperabilidad en vivo contra el daemon de PC (`aesy`).

## Revisión posterior · 2026-12-29

- `Engine.channelSync` detecta cuando ya se ejecuta en el hilo del motor y resuelve `channel` ahí mismo, evitando que el hilo espere una acción que quedó en su propia cola.
- El resultado de `channel` conserva el indicador `plus`; el emisor de archivos activa `aesySum`, adjunta los 32 bytes SHA-256 y agrega `lastModified` cuando el proveedor informa `DATE_MODIFIED`.
- Al recibir, primero se valida el flujo, se cierra el descriptor de salida y se hace `commit()`; recién después `SSLSocket.close()` manda el cierre ordenado que confirma el guardado. Con `plus`, quien envía cierra su salida TLS y espera hasta 10 s el `close_notify` del receptor; un cierre TLS truncado da `integrity`.
- Los abortos y cancelaciones cierran el `Socket` TCP subyacente con `SO_LINGER=0`. El socket de lectura queda registrado antes de conectarse y cancelarlo despierta una lectura bloqueada. Los descriptores compartidos se abren en `ShareActivity` antes de terminar; la cola conserva descriptor, nombre, tamaño y fecha, y los cierra al finalizar, cancelar, rechazar o quitar permisos.
- Los eventos de progreso continúan cada 100 ms; las notificaciones se limitan a una por 500 ms y cada avance renueva el `WakeLock`. Las recepciones simultáneas se limitan a ocho por equipo (`busy` en la novena). Los permisos de archivos se recalculan para todo equipo emparejado, incluso desconectado, y un envío sin canal emite `failed`/`offline`.
- La conexión de enlace saliente busca una red de confianza con una ruta que cubra la dirección remota y enlaza el socket antes de conectar; sin ruta coincidente usa la salida predeterminada. El `MulticastLock` se mantiene solo cuando hay un equipo emparejado desconectado.
- **Pruebas agregadas:** el test JVM pasa `share.request` por `Engine.runAction` en las dos direcciones, llama `channelSync` desde `onPacket`, valida el cierre ordenado con SHA-256, comprueba que un TCP abortado no confirma y mide que cancelar despierta la lectura TLS. En la prueba Engine ambas puntas son Engines/Core JVM en loopback con estado emparejado precargado; no es una prueba contra el daemon Blood.
- **Qué no se probó en este paso:** no se usó el teléfono; el ciclo real de URI grants/SAF y `MediaStore.commit` no se ejercitó en Android, ni la transferencia se probó contra el daemon real. No se ensambló APK en este paso; sí se ejecutó la compilación Kotlin del módulo, que pasó. Las funciones nuevas siguen fuera de esta revisión.
- `mobile/modules/aesy/test.sh`: `OK TODAS LAS PRUEBAS PASARON`. `:aesy:compileReleaseKotlin`: `BUILD SUCCESSFUL` (45 tareas: 1 ejecutada, 44 actualizadas).
