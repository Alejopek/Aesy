# Informe · Motor de Android (`dev.aesy`)

## Decisiones

- **Hilo único para `Core`:** `Engine` usa `HandlerThread("aesy-engine")` detrás de la interfaz `EngineScheduler`, de modo que ninguna llamada a `Core.open`/`step`/`close` ocurre fuera de ese hilo y la lógica se puede probar en la JVM sin Android.
- **Identidad en Android Keystore (LO-4):** `KeystoreIdentity` genera un ID hexadecimal de 32 caracteres una vez y una clave EC P-256 no exportable con certificado autofirmado (`CN=<id>, OU=KDE Connect, O=KDE`, vigencia −1 a +10 años). Se declaran los digests `NONE`, `SHA256`, `SHA384` y `SHA512` para cubrir lo que pida Conscrypt en TLS 1.2/1.3. En pruebas JVM la clave se inyecta con `IdentityMaterial` sin salir de `KeystoreIdentity`.
- **TLS mutuo y límites (ID-3, ID-4, LI-1, LI-2):** `Tls.upgrade` habilita solo TLS 1.2/1.3, exige certificado de cliente (`needClientAuth`), desactiva caché de sesiones (`sessionCacheSize = 0`, `sessionTimeout = 1`), fija plazo de 5 s al saludo y compara el certificado hoja byte a byte cuando `pinned` no está vacío (lanzando `PinMismatchException` para enviar `closed` con `pin: true`). `LinkConnection` lee la identidad previa a TLS de a un byte hasta `\n` con tope de 8192 bytes, lee bloques de hasta 16 KiB después de `secured`, corta si la cola de salida supera 4 MiB y espera sobre `queuedBytes` (que baja recién después de escribir) antes de iniciar TLS.
- **Red y descubrimiento:** TCP escucha en el primer puerto libre de 1716 a 1764. UDP escucha en 1716 con `MulticastLock` y tope de 8192 bytes por datagrama. `NetworkRequest.Builder` quita `NOT_VPN` e `INTERNET`, y los anuncios salen por cada red Wi-Fi, Ethernet o VPN usando `network.bindSocket` en un `DatagramSocket` propio. Los bucles de `accept` y UDP esperan 1 s ante errores pasajeros y solo salen cuando el socket se cierra.
- **Guardado, servicio y funciones simples:** `devices.json` se escribe con `AtomicFile` antes de seguir con la próxima acción. `withAesy.js` configura `android:allowBackup="false"` y `android:dataExtractionRules="@xml/data_extraction_rules"`. `fatalError` se limpia al arrancar bien y tras un reinicio de Blood se republica `devices`. `blocked` se emite como `{"event":"blocked","id","feature"}`. La notificación de encontrar teléfono enlaza `setContentIntent` y `setDeleteIntent` a `StopAlarmReceiver`. Todos los textos visibles viven en `res/values/strings.xml` y `res/values-es/strings.xml`.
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
- **Qué no se probó en este paso:** no se usó el teléfono; el ciclo real de URI grants/SAF y `MediaStore.commit` no se ejercitó en Android, ni la transferencia se probó contra el daemon real. No se ensambló APK en este paso; sí se ejecutó la compilación Kotlin del módulo, que pasó. Multimedia, portapapeles, touchpad/teclado y estado/accesos siguen fuera de esta revisión.
- `mobile/modules/aesy/test.sh`: `OK TODAS LAS PRUEBAS PASARON`. `:aesy:compileReleaseKotlin`: `BUILD SUCCESSFUL` (45 tareas: 1 ejecutada, 44 actualizadas).

## Notificaciones · revisión del 2026-12-29

- `NotificationPlugin.kt` conecta `NotificationListenerService` con los pares conectados. Envía clave, aplicación, título, texto, ticker, hora, claridad/canal, acciones y solo cuando corresponde un ID de respuesta aleatorio; conserva las notificaciones vigentes hasta un máximo de 200.
- `NotificationPolicy.kt` no depende de Android: excluye Aesy, avisos continuos, resúmenes, multimedia y canal de importancia mínima; limita título/texto/ticker y acciones; deduplica actualizaciones por texto; valida por destinatario las solicitudes de cancelar, responder o ejecutar acciones. El filtro guarda paquete, nombre y estado en preferencias; la política nunca guarda texto, título, ticker ni respuestas y no registra contenido (RE-1).
- El servicio `AesyNotificationListener` lleva `android:exported="true"` porque Android necesita enlazarse desde el sistema de ajustes de acceso a notificaciones; `android.permission.BIND_NOTIFICATION_LISTENER_SERVICE` restringe ese enlace al sistema. Se agregó su etiqueta en inglés y español.
- `ACCEPTS` y `SENDS` ahora son conjuntos distintos que reflejan los paquetes implementados en el teléfono.
- **JVM medido:** `mobile/modules/aesy/test.sh` pasó. Las aserciones cubren propia/ongoing/resumen/media/min, deduplicación de mismo texto, reenvío de texto distinto, cancelación a destinatario, acción y reply de equipo no destinatario, filtro apagado y restaurado, y límites 4096/8/200.
- **Android medido:** `:aesy:compileReleaseKotlin` pasó (`BUILD SUCCESSFUL in 31s`, 45 tareas: 1 ejecutada, 44 actualizadas). No se pidió ni produjo APK.
- **No probado:** acceso concedido en un teléfono, comportamiento de las variantes de fabricantes, `RemoteInput`/`PendingIntent` real ni interoperabilidad en vivo con la PC.

## Multimedia del teléfono · revisión del 2026-12-29

- `MediaPlugin.kt` implementa `kdeconnect.mpris` y `kdeconnect.mpris.request`; reutiliza `AesyNotificationListener` para observar `MediaSessionManager.getActiveSessions`. Cuando Android no concede el acceso, el listener publica una lista vacía. La interfaz de la app no solicita el acceso automáticamente.
- `MediaPolicy.kt` es la política JVM: limita sesiones a 16, título/artista/álbum a 512 caracteres, posición y duración a 24 horas y volumen a 0–100; decide el player list, los deltas y las acciones permitidas; y limita el envío a cuatro paquetes por segundo por reproductor. No inspecciona claves de carátulas y no registra títulos ni artistas.
- Se reflejan Play, Pause, PlayPause, Stop, Next, Previous, Seek, SetPosition y setVolume. Seek usa microsegundos relativos del protocolo y SetPosition milisegundos absolutos; ambos se acotan por la duración conocida. Solo se publica volumen cuando el controlador expone control absoluto. Las solicitudes solo se tramitan desde pares conectados y autorizados por el filtro de paquetes de Core.
- Se agregó `kdeconnect.mpris.request` a `ACCEPTS` y `kdeconnect.mpris` a `SENDS`. `AesyNotificationListener` ya estaba exportado con `BIND_NOTIFICATION_LISTENER_SERVICE` por el requisito de Android para acceso a notificaciones; multimedia reutiliza ese acceso.
- **JVM medido:** `mobile/modules/aesy/test.sh` pasó. Las pruebas cubren lista y delta, deduplicación, topes de sesiones/texto/posición/volumen, acciones válidas e inválidas y el límite de cuatro paquetes con envío del estado más reciente al abrirse la ventana.
- **Android medido:** `:aesy:compileReleaseKotlin` pasó con el SDK local (`BUILD SUCCESSFUL`, 45 tareas: 1 ejecutada y 44 actualizadas; no se generó APK). Una primera pasada encontró firmas Android incorrectas para el callback y el control de volumen; se corrigieron antes de la pasada final.
- **No probado:** no se usó un teléfono. No se comprobó el acceso concedido a sesiones, el control real de reproductores, la disponibilidad de volumen absoluto ni la interoperabilidad multimedia en vivo con la PC; tampoco se generó APK en este paso.

## Multimedia · correcciones de concurrencia y nombres

- `onPacket` y `sessionsChanged` ejecutan sus accesos a controladores en el handler principal. Las respuestas salen por `AesyService.sendPacket`; la acción recibida sigue sujeta a la sesión y los permisos de Core.
- `MediaPolicy` asigna nombres visibles desde la etiqueta de aplicación, con sufijos por sesión repetida, y conserva la asignación mientras esa sesión siga activa. `MediaPlugin` compara sesiones por `sessionToken` y retiene el controlador y callback existentes cuando Android entrega wrappers nuevos.
- `pos` se proyecta desde `PlaybackState.position` y `lastPositionUpdateTime` usando `elapsedRealtime` y `playbackSpeed`, y se limita por la duración configurada.
- **Medido:** `mobile/modules/aesy/test.sh` pasó con pruebas de nombres duplicados estables y posición proyectada (1000 ms + 1000 ms × 1.5 = 2500 ms). `:aesy:compileReleaseKotlin` pasó (45 tareas; 1 ejecutada y 44 actualizadas).
- **No probado:** no se ejecutó en teléfono; la identidad real de sesiones repetidas y el avance de posición de reproductores reales quedan pendientes de medición en Android.

## Portapapeles

- `ClipboardPolicy.kt` decide si aceptar texto local/remoto, descarta más de 256 KiB UTF-8, registra el tiempo del último cambio propio incluso si era sensible, deduplica cambios locales y suprime el eco del texto remoto durante una ventana corta. Un `.connect` solo se aplica si su `timestamp` supera el último cambio propio; el paquete sin timestamp se aplica directamente.
- `ClipboardPlugin.kt` escribe entradas remotas como texto plano sin devolverlas. Escucha cambios mientras la app vive; si Android no deja leer en segundo plano, no obtiene ni envía el contenido. La Activity translúcida lee y envía solo por acción manual, y cierra enseguida. Un mosaico de ajustes rápidos y una acción en la notificación del servicio abren esa Activity.
- `ClipboardReadActivity` es `exported=false` porque solo se inicia explícitamente desde Aesy. `ClipboardTileService` es exportado porque Android tiene que enlazarse para mostrar y accionar el mosaico; `BIND_QUICK_SETTINGS_TILE` limita el enlace al sistema. No se agregaron entradas de portapapeles a registros (RE-1); si una persona pide enviar contenido marcado sensible, se muestra un aviso breve (EN-3).
- `ACCEPTS` y `SENDS` incluyen los paquetes de portapapeles y los tipos MPRIS, volumen, teclado, tema y acciones de la interfaz especificados.
- **JVM medido:** `mobile/modules/aesy/test.sh` pasó; cubre sensible, no texto, 256 KiB exactos y exceso, duplicados, eco, timestamps anteriores/iguales/nuevos y cambio sensible propio (EN-3).
- **Android medido:** `:aesy:compileReleaseKotlin` pasó; no se generó APK.
- **No probado:** no se usó un teléfono para comprobar el enfoque requerido por Android 10+, extracción de extras sensibles, mosaico ni acción de notificación.

## Correcciones del portapapeles · 2026-12-29

- En API 34+ el mosaico abre la actividad con `startActivityAndCollapse(PendingIntent)` inmutable; las versiones previas conservan el overload de `Intent`.
- `ClipboardReadActivity` espera `onWindowFocusChanged(true)` y lee una vez, cuando Android puede exponer el portapapeles a la app enfocada.
- Los envíos manuales y en vivo usan `kdeconnect.clipboard` sin timestamp, que evita descartar cambios cuando los relojes de los equipos difieren. `SENDS` anuncia ese tipo.
- El envío manual avisa si el portapapeles está marcado sensible, supera 256 KiB o no hay equipo conectado; cuando se manda, muestra los nombres de los destinatarios.
- **Medido:** `mobile/modules/aesy/test.sh` pasó. `:aesy:compileReleaseKotlin` no arrancó porque Gradle no encontró el Android SDK (`ANDROID_HOME`/`sdk.dir`).
- **No probado:** no se usó el teléfono; quedan por comprobar el enfoque real del portapapeles y el mosaico en API 34+.

## Etapa 2

- **Imágenes:** `PictureCodec` limita a 96 px los íconos, 128 px las caras y 320 px imágenes y carátulas; usa PNG con canal alfa y JPEG 82→50 en los demás casos. `PictureMemory` valida las claves SHA-256 truncadas y limita cachés propias/recibidas a 128/6 MiB y 32/4 MiB. `PicturePlugin` valida base64, clave y dimensiones antes de conservar; solo responde claves que se mandaron a ese equipo para la función correspondiente. Los avisos se publican enseguida y luego reciben una actualización silenciosa si terminaron las imágenes. La app pide imágenes remotas bajo demanda y omite `aesy.picture` del flujo de `packet`.
- **Multimedia:** el volumen local se escucha con `android.media.VOLUME_CHANGED_ACTION`, que cubre Android 10–16 sin depender de `onAudioInfoChanged`. El porcentaje redondea: cada paso del teléfono vuelve a ser el mismo al ir y volver. La carátula se codifica al cambiar el tema, no en cada tecla. La lista no se reordena al pausar, aunque Android sí lo haga, y nunca anuncia la sesión propia.
- **Lo que suena en la PC:** una sola `MediaSession`, que se apaga cuando no hay nada para no quedarse con los auriculares ni las teclas. Depende del permiso Multimedia de cada equipo, no del acceso a notificaciones. `{"do":"remote_media","on"}` se guarda y viene prendido.
- **Sonar:** `aesy.ring` prende o apaga; el pedido de KDE Connect cambia el estado. Si este teléfono suena sale `{"event":"ringing","on"}`, aparte de `aesy.ringing`, que es lo que cuenta la PC de sí misma. `{"do":"hush"}` lo corta.
- **Sonidos:** `{"do":"cue","cue"}` toca `assets/aesy/<nombre>.wav` con `SoundPool` como sonido de interfaz: en silencio no suena.
- **Límite conocido:** `Engine.channel` no expone las capacidades del otro equipo, así que las claves de imagen se mandan a todos; un KDE Connect las ignora.
- **Medido:** `test.sh`, `test-touchpad.sh` y `:aesy:compileReleaseKotlin` pasan.
- **No probado en un teléfono:** teclas de volumen, pantalla de bloqueo, auriculares, descartar la notificación, íconos e imágenes de cada fabricante, lecturas `content:` y sonidos.

## Estado para la interfaz · 2026-12-29

- `snapshot` devuelve el último `devices`, los hosts manuales, los últimos paquetes de batería y tema por equipo emparejado conectado, y hasta 40 transferencias conocidas. Las cachés de batería y tema se eliminan al desconectar. El estado conserva solo eventos necesarios para la pantalla y no registra su contenido (RE-1).
- `connect` agrega una dirección con `on` ausente/verdadero o la quita con `on:false`, limita la lista a 16 y publica `hosts` al cambiar.
- **Medido:** `mobile/modules/aesy/test.sh` pasó con pruebas de orden/caché/limite de transferencias y altas/bajas/tope de direcciones.
- **No probado:** no se usó el teléfono. `:aesy:compileReleaseKotlin` sigue pendiente por falta de `ANDROID_HOME` o `sdk.dir` en este entorno.

## Eventos solo en primer plano · 2026-12-29

- `eventSink` se instala al volver la Activity al primer plano y se quita al entrar en segundo plano; `snapshot` entrega la reconstrucción completa al pedirla.
- Se retiró `EventBuffer`, su prueba y la función nativa `drain`; así el servicio no acumula novedades mientras la interfaz está oculta.
- **Medido:** las pruebas JVM ya no compilan ni ejercitan `EventBuffer`; snapshot y transferencias acotadas siguen cubiertas. La compilación Android está pendiente porque no hay ubicación de SDK configurada.
- **No probado:** no se midió el ciclo real de foreground/background en teléfono. La llamada de `drain` de `mobile/src/main.blood` queda fuera del límite de archivos de esta tarea.

## Estado, accesos y selector · 2026-12-29

- `status` informa el acceso al listener de notificaciones, `POST_NOTIFICATIONS`, la exclusión de batería, fabricante, idioma, API y acento Material You (solo API 31+).
- `AccessActivity` es transparente y no exportada: Android exige una Activity para pedir `POST_NOTIFICATIONS` en contexto visible y para abrir pantallas de ajustes. La segunda denegación permanente dirige a ajustes de notificación de Aesy. `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` se declara porque `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` lo requiere; la app nunca cambia el ajuste directamente. Xiaomi/HyperOS/MIUI intenta su pantalla de autoinicio y cae a ajustes de Aesy.
- `PickActivity` es transparente y no exportada porque `ACTION_OPEN_DOCUMENT` necesita una Activity. Abre varios archivos de cualquier tipo, abre los descriptores antes de finalizar y los entrega al mismo `FilesPlugin` que `ShareActivity`.
- `clip` envía a un solo equipo conectado con la interfaz al frente y devuelve `empty` o `sensitive` cuando corresponde. La lista de capacidades compartida anuncia los pedidos de la interfaz y una prueba JVM verifica los tipos requeridos de salida y entrada.
- **Medido:** `mobile/modules/aesy/test.sh` pasó, incluyendo snapshot, hosts y capacidades. La tarea `:aesy:compileReleaseKotlin` no pudo empezar porque falta el Android SDK configurado (`ANDROID_HOME`/`sdk.dir`).
- **No probado:** no se usó el teléfono; quedan pendientes los ajustes MIUI, el diálogo de permiso, SAF y el envío real con descriptors.

- **Verificación final:** `mobile/modules/aesy/test.sh` pasó después de los cambios finales; `ANDROID_HOME=/home/ale/Android/Sdk ./gradlew :aesy:compileReleaseKotlin` terminó `BUILD SUCCESSFUL` (45 tareas, 1 ejecutada y 44 actualizadas). No se generó APK ni se usó teléfono.
- **Integración fuera del límite:** `mobile/src/main.blood` todavía llama `drain`; esta tarea no lo pudo actualizar porque el alcance excluye `mobile/src`. La UI debe migrar esa llamada a `snapshot` y pedirlo al volver a primer plano.
