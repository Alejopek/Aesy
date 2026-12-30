# Revisión adversarial de la app Android

Escribió Claude, revisó Codex (GPT-6 Luna).

## Qué se hizo con cada una

| Falla | Resultado |
|---|---|
| Media: confirmación aplicada a otra PC | Corregida y con prueba. Alcanzaba también al texto a medio escribir y a la pantalla de permisos, y la ventana de la PC tenía lo mismo: ahora lo que está abierto es de un equipo y se cierra si ese equipo se va. |
| Baja: girar durante un envío | Corregida: esas pantallas no se rehacen al girar (`configChanges`). Falta verla en el teléfono. |

## Fallas confirmadas

### Media — una confirmación de permiso puede aplicarse a otra PC

- **Archivo:** `mobile/src/state.blood:479-482`.
- **Entrada y secuencia:** con A elegida y la función apagada, tocar una acción abre la confirmación que nombra a A. Antes de elegir «Encender», llega una actualización `devices` que quita A y deja a B. Al confirmar, `State.device()` ya no encuentra `s.picked` y devuelve B; `AllowThen` habilita la función para B y ejecuta ahí la acción.
- **Resultado:** se habilita un permiso por equipo y se envía una acción a un equipo distinto del que nombró la confirmación. La selección queda fijada en `.Do`, pero no se guarda en el mensaje `.AllowThen`.
- **Prueba:** recorrido del reducer y de `Model.put_devices`, que reemplaza la lista de equipos. `npx blood-native test` pasó sus 9 pruebas; la prueba existente de selección cubre que aparezca otro equipo y que se desconecte el equipo manejado en la pantalla Pad, pero no que desaparezca el equipo con una confirmación de permiso pendiente. No ejecuté una prueba automatizada de esta secuencia.

### Baja — rotar durante un envío puede volver a despachar el mismo contenido

- **Archivo:** `mobile/modules/aesy/android/src/main/java/dev/aesy/ShareActivity.kt:93-117`.
- **Entrada y secuencia:** una app inicia `ShareActivity` con `ACTION_SEND` o `ACTION_SEND_MULTIPLE`; con un solo equipo emparejado, `onCreate` despacha de inmediato. Si Android recrea la actividad por un cambio de configuración antes de que termine el envío, el nuevo `onCreate` procesa el mismo `Intent` otra vez. La clase no conserva un indicador de despacho ni omite el despacho cuando `savedInstanceState` no es nulo.
- **Resultado:** el texto o archivo puede mandarse dos veces al mismo equipo.
- **Prueba:** inspección del ciclo de vida y del camino de despacho. Las pruebas Kotlin pasaron, pero no hay una prueba de recreación de Activity ni hice una ejecución en Android/emulador.

## Revisado sin hallazgos confirmados

- `mobile/src`: `State`, navegación, permisos, pairing, pulso y visualización de estado. La confirmación EM-1 manda el ID y el código capturados en el botón que muestra el código; las acciones que pasan por `.Do` fijan el equipo al abrir el touchpad o iniciar la acción. `tempo` detiene la animación con `Quieto`, al ocultar la app y al abrir una página; el dibujo también considera `reduce_motion`.
- Límites y valores de multimedia en la interfaz: el parser de `core` fuerza `maxVolume` a por lo menos 1 y acota batería; no encontré división por cero en volumen. Los límites generales de red y la validación de los paquetes viven fuera del alcance de esta revisión.
- `TouchpadGestures.kt`, `TouchpadView.kt` y `TouchpadKeyboard.kt`: la cancelación y el desmontaje liberan el botón sostenido; al cambiar equipo se libera contra el ID anterior; los movimientos se agrupan y los bloques de texto respetan pares sustitutos. Las pruebas Kotlin de gestos recorrieron 20.000 secuencias aleatorias sin dejar un botón apretado.
- `AccessActivity.kt`, `PickActivity.kt`, el manifiesto y `AesyModule.kt`: los componentes de acceso y selección están declarados no exportados; `ShareActivity` sí está exportada para funcionar como destino del menú Compartir, y los servicios de app no están exportados salvo los enlazados por Android con permisos de sistema. No confirmé una forma de disparar desde otra app una función de Aesy que no requiera una acción explícita o que el servicio no autorice.
- `mobile/compartir.sh` y `mobile/release.sh`: revisé la generación de copias y el flujo de compilación; no encontré una falla confirmada en estos dos scripts.

## Pruebas y límites de la revisión

- `cd mobile && bash compartir.sh && npx blood-native test`: 9 pruebas pasaron.
- `bash mobile/modules/aesy/test.sh`: todas las pruebas pasaron, incluidas límites LI-1, plazo LI-2, identidad y permisos.
- `bash mobile/modules/aesy/test-touchpad.sh`: pasaron las pruebas de gestos, cola y texto.
- No probé con teléfono ni emulador: no confirmé visualmente la rotación, el despacho de intents externos, los permisos del sistema, el ciclo de vida real de Android ni el efecto de un servicio congelado. Tampoco hice fuzzing de la app ni medí consumo ante miles de eventos por segundo.

## Cierre

### Fallas confirmadas

#### Media — un equipo sin emparejar puede hacer sonar avisos de pairing en bucle

- **Archivo:** `core/src/core.blood:431-435, 437-461`; `mobile/modules/aesy/android/src/main/java/dev/aesy/AesyService.kt:521-541`.
- **Reglas:** PA-3 y disponibilidad de avisos para una solicitud legítima.
- **Entrada y secuencia:** sobre una misma sesión TLS de un equipo no emparejado, enviar `kdeconnect.pair` con `{"pair":true,"timestamp":<segundos actuales>}` y luego `{"pair":false}`, repitiendo el par. `pair:false` termina el pedido; el siguiente `pair:true` inicia uno nuevo. PA-3 descarta repetidos solo mientras el pedido anterior continúa pendiente.
- **Resultado:** cada ciclo hace que `notifyPairing` cancele y vuelva a publicar el aviso `IMPORTANCE_HIGH` número 9. El aviso puede sonar una y otra vez; además, mientras un pedido permanezca pendiente, `firstNotNullOfOrNull` publica solo ese equipo y no avisa de otro pedido legítimo que aparezca después.
- **Prueba:** seguí los caminos `pair_packet` → `.Changed` → `updateDevicesState` → `notifyPairing`; `blood test core` pasó (62 pruebas), pero no contiene una prueba de ráfaga de cancelar y volver a pedir. No ejecuté la notificación en Android.

#### Baja — el aviso no aplica PA-4 al nombre remoto

- **Archivo:** `mobile/modules/aesy/android/src/main/java/dev/aesy/AesyService.kt:532`.
- **Regla:** PA-4.
- **Entrada concreta:** nombre remoto de más de 32 caracteres o con salto de línea/control, recibido en la identidad del equipo.
- **Resultado:** el aviso conserva hasta 64 caracteres y solo reemplaza comillas dobles. El nombre no queda limpio ni limitado a 32 como exige PA-4; caracteres de control pueden alterar la presentación del título. No se registró contenido.
- **Prueba:** inspección del formateo aplicado al campo `name`; `mobile/modules/aesy/test.sh` pasó, pero no cubre nombre hostil en una notificación Android.

### Revisado sin fallas confirmadas

- En pairing, la interfaz muestra «Es el mismo» para ambos roles solo cuando hay código y el lado todavía no confirmó. El botón envía el ID y código visibles; `core.confirm` vuelve a comprobar ambos contra la sesión y código actual. No encontré forma de confirmar con un código distinto ni para otro equipo, y el estado de `core` no empareja un solo lado por sí solo.
- `pairingShown` evita volver a publicar el mismo ID en cada actualización normal; el ID 9 no coincide con los IDs estáticos de servicio (1) ni de encontrar teléfono (42), y los avisos de archivos usan una base aparte. `openApp()` usa un `PendingIntent` inmutable de lanzamiento. `updateDevicesState` llega por el hilo único `aesy-engine`, por lo que no encontré una carrera en `pairingShown`.
- `mobile/src/state.blood` espera el `Status` hasta recibir un `Snapshot` correcto; la limpieza al irse el equipo borra selección, texto, borrador, gesto sostenido y páginas de touchpad/permisos. En desktop, `let_go` borra la selección y el texto dirigido al equipo; `Address` y `Seed` son entradas globales.
- La corrección de rotación declara los cambios de configuración en `PickActivity` y `ShareActivity`; `SendActivity` mantiene el despacho y la propiedad de descriptores. Las pruebas Kotlin pasaron, pero no reproduje rotación real durante la selección del documento, la lectura del descriptor ni el envío.

### Pruebas de cierre y límites

- `cd mobile && bash compartir.sh && npx blood-native test`: 10 pruebas pasaron.
- `blood test core && blood test model && blood test desktop`: 62, 3 y 9 pruebas pasaron.
- `cd mobile/modules/aesy && bash test.sh && bash test-touchpad.sh`: todas pasaron; touchpad recorrió 20.000 secuencias aleatorias.
- No probé con teléfono ni emulador; no medí sonido, repetición del aviso, orden de varias solicitudes ni rotación real. La falla de repetición y el nombre fuera de PA-4 se establecieron por el recorrido concreto del código, no por una ejecución Android.

### Qué se hizo

- **Aviso en bucle: corregido.** Suena como mucho una vez por minuto; los que siguen llegan callados. Con dos
  pedidos a la vez el aviso nombra a uno solo, pero al abrir la app se ven los dos.
- **Nombre fuera de PA-4: no era una falla.** `core/src/wire.blood` lo limpia y lo recorta a 32 antes de que salga
  del motor, y tiene prueba. El recorte a 64 del aviso no hacía nada y se quitó.

## Últimos arreglos (Astra)

Revisé `9c62e3f..e74f758` sin `docs/` y los caminos que usan esos cambios. Las rutas Kotlin de esta
sección parten de `mobile/modules/aesy/android/src/main/java/dev/aesy/`. Probé con datos sintéticos en
copias bajo `/tmp`. Distingo lo observado en el motor y las interfaces de lo que requeriría Android real.

### Fallas confirmadas

#### Alta — un borrador puede salir como respuesta a otro aviso

`desktop/src/state.blood:179-185,226-229,242-243`, `desktop/src/view.blood:414-421`,
`model/src/model.blood:163-168`, `NotificationPolicy.kt:73-75,89-92,119-121` y
`NotificationPlugin.kt:80-84,131-146` (PE-2).

Abrí Responder para el aviso 1 con número de respuesta R1, escribí, recibí la cancelación y otro aviso
con el mismo ID y número R2. En la prueba de escritorio, tras aplicar cada evento y llamar a `let_go`,
Enviar produjo una orden con **R2 y el borrador anterior**. La ventana guarda solo el ID del aviso y
resuelve el destino al enviar. Si la actualización quita el número, la fila sigue ofreciendo Enviar.
Probé también ese caso y quedaron cero órdenes, el borrador vacío y ningún aviso de error.

En JVM comprobé que quitar y volver a publicar la misma clave genera otro número e invalida R1. Una
actualización sin quitarla conserva R1 aunque cambie el título, y el plugin toma la acción del aviso
actual. Si solo cambia la posibilidad de responder, la política actualiza su copia sin publicar el cambio.
Confirmé la orden mal dirigida en la PC y la selección por clave en JVM. No envié mensajes a una app real.

#### Media — una excepción interrumpe la cola y deja acciones de la tanda anterior

`Engine.kt:272-288,348-355,385-400` y `AesyService.kt:160-174,187-195,210-228` (LI-5).

En el motor JVM inyecté una acción de paquete cuyo `onPacket` lanzó una excepción, seguida por
`blocked` y `devices`. El evento de paquete ya se había publicado. La acción fallida salió de la cola,
`draining` volvió a falso y quedaron dos pendientes. El ejecutor de prueba siguió vivo y el siguiente
paso publicó ambas antes de su propio `devices`. Sin otro paso quedan pendientes. El servicio pasa la
excepción al hilo de Android sin recuperarse. Por ejemplo, `startWrite()` queda fuera del bloque que
maneja errores de escritura. No provoqué un fallo de disco ni medí el cierre del proceso.

#### Media — las escrituras reentrantes se acumulan antes del límite del transporte

`Engine.kt:163-175,272-284,318-321`, `Transport.kt:25-27,67-76`, `NotificationPlugin.kt:76-77,115-116`
y `NotificationPolicy.kt:155-158` (LI-1).

Varios pedidos de sincronización de avisos en una lectura producen varias acciones de paquete. Cada
una puede contestar con los 200 avisos actuales. Cada envío reentrante agrega su escritura al final,
detrás de los demás pedidos. El tope de 4 MiB se comprueba después, al pasar a `LinkConnection`.
Con dos motores conectados en loopback, inyecté tres acciones de paquete y un manejador que hacía
20 envíos por acción. Conté **60 escrituras** simultáneas en `pending` antes de la primera entrega al
transporte. No hay presupuesto de bytes en esa cola. La lectura de 16 KiB y el máximo de avisos acotan
cada tanda. No demostré crecimiento infinito de `pending` ni agotamiento de memoria.

#### Media — si se demora el reloj del motor, se acepta una confirmación vencida

`Engine.kt:133-160,273-281`, `AesyService.kt:160-174,208` y
`core/src/core.blood:79,460,526-542,589-601` (PA-2).

Con dos motores JVM y el mismo código visible, adelanté 31 s el reloj monótono del receptor antes
de confirmar, sin ejecutar todavía el temporizador. **Ambos quedaron emparejados**. El plazo entrante
es de 25 s. Solo `tick` lo hace efectivo y `confirm` no verifica la hora. El nuevo orden de programación
de `next` conserva esta dependencia previa. En otra prueba bloqueé una acción, pedí `devices` con 30 ms
de espera y llamé a `stop`. La llamada devolvió `timeout`, pero al liberar la acción se ejecutaron tanto
el resto de la tanda como el pedido vencido antes del cierre. La espera del llamador no cancela el trabajo.

#### Media — el primer equipo puede tapar o silenciar el pedido de otro

`AesyService.kt:519-547` y `core/src/core.blood:429-439,633-647` (PA-2, PA-3).

Con la app en segundo plano, el primer pedido entrante de A consume el minuto de sonido. En una
prueba JVM con la selección y el reloj de `notifyPairing`, pasé de A a la lista A, B al segundo.
Solo se eligió A. Tras cancelar y recibir el pedido de B a los 3 s, se eligió B con `ring=false`.
El minuto es global y supera todo el plazo de B. El aviso único no informa cuántos esperan. La app
permite elegir B en la lista y la confirmación de cada código sigue separada. No medí el sonido físico.

#### Media — se repiten los pedidos de música mientras falte el estado

`model/src/model.blood:187-198`, `mobile/src/state.blood:296-298` y
`daemon/src/remote.blood:79-82,97` (LI-1, LI-5, PE-2).

En Blood Native conté las llamadas a `requestNowPlaying` de una PC con multimedia permitida.
Diez listas idénticas de 80 nombres sin respuestas produjeron **320 pedidos**. Tras recibir
`isPlaying=false` para uno, la siguiente lista agregó 31. El parser toma hasta 64 nombres y el
modelo conserva 32 distintos. `unasked` solo mira si falta `playing`. No recuerda pedidos en curso
ni limita la frecuencia. El daemon recorre la misma lista y vuelve a pasar por `Core.send`.
El tráfico puede continuar mientras lleguen listas, incluso sin cambiar nombres. Un solo paquete
no inicia por sí mismo un bucle entre dos clientes Aesy.

#### Media — instalar y quitar destruyen un lanzador y un ícono ajenos

`instalar.sh:5-10,20-23`. En un HOME descartable creé archivos testigo en
`$XDG_DATA_HOME/applications/aesy.desktop` y `$XDG_DATA_HOME/icons/hicolor/scalable/apps/aesy.svg`.
Instalar reemplazó los dos. Volví a poner archivos ajenos en esas rutas y `--quitar` borró ambos
sin comprobar su procedencia. Conservó el estado de Aesy y otro lanzador vecino. Usé binarios
de prueba y sustitutos locales de `systemctl` y `xdg-user-dir`.

#### Media — la barra permite enviar sin conexión y se pierde el borrador

`mobile/src/main.blood:21-42`, `mobile/src/state.blood:285-293,368,424-446,474` y
`core/src/core.blood:568-571,633-637` (PE-1, PE-2).

En Blood Native abrí Texto para A, escribí y recibí A con `online=false` y B conectada. Es habitual
que el equipo emparejado siga en la lista. La barra y el texto quedaron visibles. Enviar generó una
orden para A y borró el texto antes de la respuesta. El motor rechaza el envío sin conexión. También
comprobé que abrir el touchpad con Texto activo deja la barra encima de esa pantalla. Al elegir B
explícitamente se oculta la barra y el borrador queda en memoria hasta abrir Texto de nuevo, cuando se
vacía. No observé un envío a B.

#### Baja — se descarta una copia nueva al reconectar después de vaciar el portapapeles

`ClipboardPolicy.kt:29-51,55-66` y `ClipboardPlugin.kt:54-75` (EN-3).

En JVM copié un valor local a los 100 ms, vacié el portapapeles a los 200 ms y recibí el mismo valor
con marca remota de 300 ms. Dio `Ignore` aunque ya no estaba en el teléfono. También pasó después de
una copia local marcada como sensible. Esas salidas tempranas dejan `shared` con el valor anterior.
La copia en vivo sin marca de tiempo sí dio `Apply`. Ninguna lectura marcada sensible produjo `Send`.

#### Baja — una acción filtrada sigue siendo elegible por su título

`NotificationPlugin.kt:53-55,86-89,131-146` (PE-2). Probé los dos predicados Kotlin con dos acciones
del mismo título, primero una con entrada de texto y después una común. La lista publicada ofreció
solo la común. Al elegirla, la búsqueda por título sobre el arreglo original seleccionó la primera
sin texto. Confirmé la selección con objetos de prueba. El efecto de ejecutar ese `PendingIntent`
depende de la app.

#### Baja — el cartel del equipo anterior se ve al cambiar de selección

`desktop/src/view.blood:253-259`, `desktop/src/state.blood:121-131,166,192-193` y
`desktop/src/main.blood:22` (PE-1). Al tocar una función apagada para A y elegir B antes de 4,5 s,
el cartel sigue diciendo que está apagada para «este equipo». Probé `Toast` seguido de `Pick(B)` y
verifiqué que se conservaba el texto anterior. Un `Hush` viejo sí respeta el cartel que lo reemplaza.
El cartel no cambia permisos ni contiene el borrador.

#### Baja — una ruta con un código de campo cambia el ejecutable del lanzador

`instalar.sh:22-23`. Con HOME terminado en `Casa%f`, el archivo pasó `desktop-file-validate`, pero
`gio launch` interpretó `%f` y buscó el ejecutable en `Casa/.local/bin`. Con espacios en HOME y en
ambas rutas XDG abrió el binario de prueba correcto.

### Riesgos sin confirmar en el sistema real

- En `Transport.kt:159-165` y `Engine.kt:106-112,213-218` cada lectura se publica en el mismo
  `Handler` sin esperar el drenaje. Una acción lenta podría acumular tareas de entrada fuera de
  `pending`. No medí esa cola en Android ni probé saturación sostenida.
- En `ClipboardPolicy.kt:40-48,63-74` comprobé que el primer callback de una copia remota nueva a los
  1501 ms puede producir `Send`. Dentro de la ventana se descartó. No comprobé que Android lo demore
  así ni un eco continuo. La PC descarta el valor que ya tiene en `daemon/src/desk.blood:194-205`.
- No comprobé una entrega a otra conversación real, el comportamiento de notificaciones agrupadas
  de HyperOS, la superposición física del teclado ni el vencimiento tras suspender un teléfono.

### Controles y pruebas

- TCP, UDP, TLS, solicitudes externas, reloj y cierre pasan por el hilo `aesy-engine`.
  `sendPacket` y `channelSync` entran directamente si ya están ahí, igual que `coded` al calcular el
  código. Un temporizador no interrumpe una acción en curso. El paso anidado sustituye el plazo previo
  y `handleCrash` vacía la cola cuando el puente devuelve nulo o JSON inválido. Pasaron las pruebas de
  emparejamiento en ambos sentidos y consulta reentrante del canal.
- Con el plugin real de Expo y un manifiesto sintético, `withAesy.js:4-12` cambió solo los dos íconos
  y las dos opciones de respaldo de la primera aplicación. El chequeo de `mobile/release.sh:24-26`
  aceptó los artefactos locales y rechazó una copia con el hash cambiado. Encontré el mismo valor en
  el JavaScript y la biblioteca arm64 del APK existente. El script verifica los intermedios. No hice
  otra compilación de distribución ni instalé el APK.
- Con Blood 0.0.26 y Clang 22, sin caché de resultados, pasaron 62 pruebas de `core`, 3 de `model`,
  10 de `desktop`, 5 de `daemon` y 11 de la app con `bash compartir.sh && npx blood-native test`.
  Pasaron `test.sh` y `test-touchpad.sh` con entrada cerrada, incluidas 20.000 secuencias de gestos.
  Los casos adicionales fueron temporales. No usé el teléfono, un emulador ni el servicio del usuario.

### Qué se hizo

| Falla | Resultado |
|---|---|
| Alta: borrador hacia otro aviso | Corregida en los dos lados. La ventana guarda el número de respuesta del momento en que se empezó a escribir, y el teléfono da un número nuevo si cambia la conversación. Antes lo conservaba aunque cambiara el título, así que el arreglo solo en la ventana no alcanzaba. |
| Media: excepción en la cola | Corregida: cada acción falla sola, se anota su nombre y siguen las demás. |
| Media: escrituras acumuladas | Corregida en el origen: pedir todos los avisos vale una vez por segundo por equipo. |
| Media: confirmación vencida | Corregida en `core/`: confirmar y aceptar miran el plazo. Una orden que se contestó como vencida ya no se ejecuta después. |
| Media: un pedido silencia a otro | Corregida: suena por equipo, con un tope de tres por minuto, y el aviso dice cuántos esperan. |
| Media: pedidos de música repetidos | Corregida: se pregunta una vez por reproductor que aparece. |
| Media: instalador | Corregida: anota lo que pone y no toca lo demás. |
| Media: barra sin conexión | Corregida: no manda, avisa y conserva el borrador. Abrir el touchpad la cierra. |
| Baja: copia descartada | Corregida. Al revisarla apareció otra: volver a copiar lo último enviado, después de recibir otra cosa, no salía. |
| Baja: acción por título | Corregida: se elige entre las mismas que se ofrecieron. |
| Baja: cartel del equipo anterior | Corregida. |
| Baja: `%f` en la ruta | Corregida, también en `ReadWritePaths`. |
| Riesgo: tareas de entrada sin tope | Corregido: 4 lecturas por conexión y 64 de desconocidos. Con el motor frenado y 200 paquetes más 1000 anuncios, la cola no pasa de ese tope y no se pierde ningún paquete. |

Aparte, probando en el emulador: abrir la app desde el aviso de emparejar hacía que los equipos se reconectaran y
el pedido se perdía. Ahora pasa a la conexión nueva, que tiene que usar el mismo certificado (`core/src/core.blood`,
`introduce`).
