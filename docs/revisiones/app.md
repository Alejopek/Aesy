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

### Comprobación (Astra)

Revisé `e74f758..603ec11` sin `docs/`. **Cerradas 7 de 12**. Siguen abiertas una alta, dos medias y
dos bajas. Encontré además **una alta, cinco medias y tres bajas**. Cuento como abierta una falla si
todavía reproduje el efecto por otra variante del mismo camino. Las rutas Kotlin parten de
`mobile/modules/aesy/android/src/main/java/dev/aesy/`.

#### Las doce anteriores

| Falla | Resultado y prueba |
|---|---|
| Alta · respuesta a otro aviso (PE-2) | **Abierta.** En Blood, cancelar y reponer con R2 o quitar la respuesta borra el borrador, avisa y produce cero órdenes. En JVM cambió el número al variar el título sin otros identificadores. Persisten coincidencias entre conversaciones distintas, detalladas abajo. |
| Media · excepción en la cola (LI-5) | **Cerrada.** Inyecté `packet`, `blocked` y `devices`. Al lanzar desde `onPacket` se informó `packet`, salieron los dos eventos siguientes en la misma tanda y quedó vacía la cola. También pasó la prueba que falla al avisar del emparejamiento. |
| Media · escrituras reentrantes (LI-1) | **Abierta.** Con la política nueva, tres solicitudes al mismo instante para 20 avisos dieron un máximo de 20 escrituras en vez de 60. Una única sincronización de 200 superó los 4 MiB antes de llegar al transporte. |
| Media · confirmación vencida (PA-2) | **Cerrada para el pedido pendiente.** Adelanté 31 s el reloj del receptor JVM sin ejecutar el temporizador. Recibí `refused` y ambos quedaron sin emparejar. En Blood, a los 25 s entrantes y 30 s salientes, confirmar dio falso y emitió el rechazo. Una aceptación sin marca a los 30 s tampoco emparejó. Abajo distingo la repetición del pedido y el tiempo de espera del llamador. |
| Media · un pedido silencia a otro (PA-3) | **Cerrada.** A a los 0 s y B al segundo dieron sonido en la política, repetir B a los 3 s dio silencio. Pasó el límite de tres y su renovación al minuto. Verifiqué la selección de los nuevos y el contador en `AesyService.kt:528-552`. |
| Media · pedidos de música (LI-1, LI-5) | **Cerrada.** En Blood Native, diez listas iguales de 80 nombres dejaron 32 llamadas a `requestNowPlaying` en total, antes eran 320. Tras indicar que uno estaba detenido, otra lista agregó cero. El daemon también recorre solo el resultado de `list_players`. |
| Media · archivos ajenos | **Abierta.** La primera instalación rechazó los testigos y quitar sin lista los conservó. Después de instalar correctamente, reemplacé el lanzador y el ícono por otros archivos. `--quitar` borró los dos. También comprobé el caso de instalación incompleta. |
| Media · texto sin conexión (PE-2) | **Cerrada.** Con A desconectada y B en línea, Enviar mantuvo el texto, avisó y dejó cero pedidos. Al volver A se pudo enviar y abrir el touchpad cerró la barra. El caso sin emparejamiento se informa aparte. |
| Baja · copia descartada (EN-3) | **Abierta.** Pasaron vacío, copia sensible y recopia tras un cambio remoto. Al anteponer una recepción remota a los 50 ms, volvió a fallar la secuencia local de 100, 200 y 300 ms. |
| Baja · acción filtrada (PE-2) | **Cerrada.** Con dos acciones homónimas de prueba, primero la que pide texto, los predicados de `NotificationPlugin.kt:55,137-143` ofrecieron y eligieron la segunda. |
| Baja · cartel anterior (PE-1) | **Abierta.** `Toast` y `Pick(B)` lo limpiaron. Con el evento `reply` para B cambiaron el equipo y la página y se conservó el cartel de A. Véase la falla alta nueva. |
| Baja · ruta con `%f` | **Cerrada.** Con espacios y `%f` en HOME y rutas XDG, `desktop-file-validate` pasó y `gio launch` ejecutó el binario testigo en la ruta literal. Verifiqué ambos `%%f` de `ReadWritePaths` en el archivo generado. |

#### Cómo se reproducen las que siguen abiertas

- **Alta · dos conversaciones reciben el mismo número.** `NotificationPlugin.kt:35,57,60,85-88,139-152`
  y `NotificationPolicy.kt:77-81,95-101,139-141` (PE-2). Publiqué, marqué como enviado y actualicé la
  misma clave sin cancelación. Probé dos contactos homónimos sin acceso directo ni grupo, un acceso
  directo X que pasa a un grupo llamado X y dos títulos distintos con grupo vacío. En los tres casos
  la política mantuvo R1 y resolvió R1 a la misma clave. Se compara solo el texto elegido, sin
  distinguir de dónde salió. Si la app cambia el destinatario de la acción, ambas consultas siguen
  autorizando la acción actual. Comprobé el enrutamiento en JVM, sin enviar respuestas reales.
- **Media · una tanda todavía supera el presupuesto del transporte.** `NotificationPolicy.kt:116-127`,
  `NotificationPlugin.kt:78-79,121-123`, `Engine.kt:178-190,288-300,338-342` y `Transport.kt:30,73-82`
  (LI-1). En dos motores JVM por loopback, desde un manejador reentrante recorrí una sola llamada a
  `sync` y usé la conversión a paquete del plugin. Con 200 avisos sintéticos de 4096 comillas y ocho
  acciones de 1024 caracteres cada uno conté **200 escrituras y 4.956.890 bytes** al decodificar los
  datos de `pending` antes de salir del manejador. Los 4.194.304 bytes se comprueban después en
  `enqueue`. No medí agotamiento de memoria ni crecimiento ilimitado.
- **Media · la lista atribuye archivos por ruta.** `instalar.sh:8-15,19-23,29-33`. Además de borrar
  reemplazos, registró siete rutas antes de fallar por falta de `build/aesy-ventana`. Creé el lanzador
  y el ícono después del fallo, cuando todavía no existían. Quitar borró ambos aunque el instalador
  nunca había llegado a escribirlos.
- **Baja · se confunde un vaciado con el eco de una copia anterior.** `ClipboardPolicy.kt:35-41,44-56,63-73`
  (EN-3). Recibir X a los 50 ms, copiar Y a los 100, vaciar a los 200 y recibir Y con marca 300 dio
  `Ignore`. Sin el primer paso dio `Apply`. Al copiar Y queda pendiente la supresión de X y el primer
  nulo la consume sin borrar `shared`. No observé que saliera texto marcado sensible.

#### Hallazgos nuevos confirmados

**Alta · Responder en B puede llevarse el borrador de A (PE-2).**
`desktop/src/state.blood:122-134,155-159,226-237`, `desktop/src/view.blood:217-221,414-418` y
`desktop/src/main.blood:109-111`. El aviso de B todavía puede ofrecer Responder en el escritorio si
una actualización silenciosa le quitó esa posibilidad en el modelo. El daemon omite mostrar esa
actualización y la acción anterior publica `reply` con el ID y la clave del aviso
(`daemon/src/notes.blood:70-73,95-98,187`). La ventana ejecuta `let_go` antes de `take`. Este último
selecciona B y, si no encuentra número, conserva lo que A tenía abierto, incluido el cartel.

Con dos equipos conectados y autorizados, escribí en Texto para A, apliqué el evento para un aviso
ausente de B y pulsé Enviar. La única orden llevaba B y el texto de A. Repetí con una respuesta R1
para A y un aviso de igual clave sin respuesta en B. La orden llevaba B, R1 y el borrador de A.
Hace falta pulsar Enviar. Aunque B descarte R1, el contenido ya se dirige a B. Probé el estado y la
orden de la ventana, sin ejecutar el servicio de notificaciones del escritorio.

**Media · el orden del cierre puede dejar un solo certificado guardado (PA-1, PA-2).**
`core/src/core.blood:251-267,350-367,450-458,554-563,631-644`. Usé dos nodos de `core/src/net_tests.blood`.
La PC pidió, el teléfono confirmó y la PC recibió la aceptación sin confirmar todavía. A los 6 s el
teléfono procesó primero la identidad nueva. Entregué a la PC el cierre viejo antes que la identidad
nueva. `forget` descartó el pedido que `introduce` necesitaba trasladar. A los 120 s, tras `tick`, solo
el teléfono había guardado el emparejamiento, sin paquetes pendientes ni próximo temporizador en
ninguna punta. Probé el motor aislado. El tráfico posterior de los plugins podría provocar un rechazo.

También confirmé primero en la PC y dejé en vuelo la aceptación del teléfono en el enlace anterior.
Al sustituirlo en ambas puntas se perdió la aceptación. Quedaron distintos hasta que a los 30 s la PC
envió el rechazo y ambos quedaron sin emparejar. En una llamada cruzada ganó el enlace del ID mayor.
Cuando ganó el nuevo, adelantar el cierre viejo hizo perder el pedido en una punta. Entregando antes
las dos identidades se emparejaron ambos. Si ganó el viejo, conservó el pedido y ambos terminaron bien.

**Media · repetir la misma marca al vencer habilita el código anterior (PA-2, PA-3).**
`core/src/core.blood:445-449,460-472,489-505,548-562`. En el simulador repetí el paquete entrante
original con idéntica marca. A los 24.999 ms quedaba 1 ms. A los 25.000 y 50.000 ms volvió a haber
25.000 ms y el código fue el mismo. A los 51.000 ms se aceptó la confirmación con el código inicial.
Se termina el pedido y en el mismo paso se vuelve a admitir la marca dentro de la tolerancia de reloj.
Esto requiere al mismo interlocutor y una confirmación local. La reconexión por sí sola conservó el
vencimiento y otro certificado no heredó el pedido. Una aceptación a los 29.999 ms dio los 30 s
adicionales previstos y reconectar no los renovó.

**Media · UDP puede dejar sin turno a una reconexión conocida (LI-1, LI-3).**
`Engine.kt:58-59,84-95,116-123`. Frené el ejecutor con un certificado ya guardado. Le pasé 64
datagramas de un byte desde una misma dirección, antes de la validación del motor. El siguiente
socket TCP local recibió fin de archivo antes del saludo y el anuncio válido del equipo conocido
no entró en la cola. Tras liberar el ejecutor recuperé los 64 permisos y el mismo anuncio llegó a TLS.
Comprobé el rechazo durante la saturación, sin medir cuánto podría durar en una red real.

**Media · una orden iniciada puede ejecutarse después de devolver `timeout`.**
`Engine.kt:144-175,273-279`. La orden aún en cola sí se canceló. En otra prueba detuve el hilo en
`acquireWorkLock`, después de consultar `abandoned` y antes de llamar al núcleo. Pedí `reject` para
un equipo emparejado. A los 100 ms recibí `timeout` con el equipo todavía emparejado. Solté la barrera
y se desemparejó. La prueba fuerza esa pausa, sin estimar su frecuencia en Android.

**Media · el archivo de la lista puede sobrescribir otro archivo.**
`instalar.sh:10-15,19-23,28-29`. Puse un enlace simbólico en `$XDG_DATA_HOME/aesy/instalado` hacia
un testigo en el HOME descartable. El control de colisiones excluye la propia lista y la redirección
siguió el enlace. El testigo quedó reemplazado por las siete rutas. Hace falta que el enlace ya exista.

**Baja · volver a pedir localmente queda bloqueado hasta limpiar el pedido (PA-2).**
`core/src/core.blood:482-486,536-540,617-620`. Sin `tick`, al vencer tanto un pedido entrante como
uno saliente, `next_tick` dio cero pero `pair` devolvió falso sin acciones. Tras expirar con `confirm`,
`pair` funcionó 1 ms después. Un pedido remoto con marca nueva sí se admitió al vencer.

**Baja · la barra pierde el texto si el equipo sigue en línea pero se desempareja (PE-2).**
`mobile/src/state.blood:285-293,426-430,444-446` y `core/src/core.blood:591-595`. En Blood Native
pasé de A emparejada a A desconectada y luego a A en línea sin emparejar, con B disponible. El primer
Enviar conservó el borrador. El segundo lo vació y dejó una orden que el motor rechaza por falta de
emparejamiento. No comprobé un envío a B.

**Baja · una comilla en HOME invalida el lanzador.** `instalar.sh:36-38`. Con un HOME terminado en
`Casa"dos`, `desktop-file-validate` informó una comilla sin cerrar en `Exec` y `gio launch` no abrió
el testigo. No probé la interpretación de esa ruta por systemd.

#### Límites y riesgos sin confirmar

- En JVM simulé una pausa entre `policy.posted` y `active[key] = sbn` (`NotificationPlugin.kt:39-63,78-88`).
  Con accesos directos distintos, `sync` ya devolvía R2 y ambas consultas de R2 pasaban mientras el
  mapa aún contenía el aviso de R1. No comprobé que una respuesta complete el viaje en esa ventana
  en Android. No la cuento como otra falla confirmada.
- En `Transport.kt:165-176` y `Engine.kt:228-234`, la tarea devuelve el permiso antes de procesar la
  lectura. Con 200 paquetes y 1000 anuncios medí 69 tareas en cola, recibí los 200 paquetes y recuperé
  los cuatro permisos de lectura. No encontré una pérdida permanente con el ejecutor activo.
  `AesyService.kt:159-172` quita solo el temporizador. No probé un `Handler` que rechace trabajo al cerrar.
- En una copia temporal con Blood 0.0.26 y Clang 22 pasaron las suites originales de `core` (64),
  `model` (3), `desktop` (11), `daemon` (5) y la app (12 con `bash compartir.sh && npx blood-native test`).
  Pasaron `test.sh` y `test-touchpad.sh` con entrada cerrada, incluidas 20.000 secuencias de gestos.
  Los casos adicionales quedaron fuera del repositorio. Usé datos sintéticos, loopback, HOME y XDG
  descartables, binarios testigo y sustitutos de `systemctl` y `xdg-user-dir`. No usé teléfono, emulador
  ni servicios del usuario. No medí sonido, teclado físico ni entrega a una app real.

### Qué se hizo con la comprobación

| Falla | Resultado |
|---|---|
| Alta: dos conversaciones con el mismo número | Corregida: la conversación guarda de dónde salió (acceso directo, grupo o título), y sin acceso directo también tiene que ser igual el `PendingIntent` de la respuesta. La política y el aviso activo cambian juntos, así que tampoco queda la carrera. |
| Alta: el borrador de A sale hacia B | Corregida: cambiar de equipo pasa siempre por `turn_to`, que cierra lo escrito y lo dicho. |
| Media: una tanda pasa los 4 MiB | Corregida: se mandan los avisos más nuevos que entren en 512 Ki caracteres. |
| Media: el instalador atribuye por ruta | Corregida: guarda la suma de cada archivo y la anota al ponerlo. |
| Media: un solo certificado guardado | Corregida en `core/`: al cerrarse la conexión vieja, el pedido pasa a la nueva si ya mostró el mismo certificado. Prueba con 400 órdenes de llegada al azar. Una aceptación perdida **en vuelo** por la conexión vieja sigue terminando en los dos sin emparejar a los 30 s: es seguro, y hay que pedir de nuevo. |
| Media: repetir la marca | Corregida: una marca que ya se usó en esa conexión se rechaza. |
| Media: UDP deja afuera a TCP | Corregida: turnos separados, y uno cada medio segundo por dirección antes de la cola. |
| Media: orden después de `timeout` | Corregida: la toma uno solo, el motor o quien espera. Si ya empezó, se espera el resultado real. |
| Media: la lista sigue un enlace | Corregida: si es un enlace, no sigue. |
| Baja: vaciado tomado por eco | Corregida. |
| Baja: pedir de nuevo sin `tick` | Corregida. |
| Baja: barra con el equipo desemparejado | Corregida. |
| Baja: comilla en HOME | Se niega a instalar y dice por qué. |

### Segunda comprobación (Astra)

Revisé `603ec11..350c82d` sin `docs/`. **Cerradas 7 de 14**. Cuento las 13 filas de la tabla anterior
y el cartel, que se había informado por separado. Siguen abiertas **una alta, cuatro medias y dos
bajas** por variantes que reproduje. Encontré además **una alta, dos medias y cuatro bajas**. Las
rutas Kotlin parten de `mobile/modules/aesy/android/src/main/java/dev/aesy/`.

#### Resultado de cada arreglo

| Falla | Resultado y prueba |
|---|---|
| Alta · dos conversaciones con el mismo número (PE-2) | **Abierta si se reutiliza la operación de respuesta.** Cambió el número en los tres casos anteriores con operaciones distintas para los homónimos, al pasar de acceso directo X a grupo X y al cambiar el título con grupo vacío. Con título y operación iguales pude resolver el número anterior al segundo destinatario simulado. |
| Alta · Responder en B se lleva el borrador de A (PE-2) | **Cerrada para el borrador que ya estaba abierto.** Probé Texto y respuesta R1, con aviso ausente o sin respuesta en B. `turn_to` vació el campo y Enviar produjo cero órdenes. También pasaron cancelación y reposición con R2. Abajo hay otro camino, que empieza con B ausente antes de escribir. |
| Media · tanda de más de 4 MiB (LI-1) | **Abierta.** El caso de las comillas bajó a 40 escrituras y 991.400 bytes. Con texto que se expande al codificar medí 113 y 5.573.712 bytes. |
| Media · el instalador atribuye por ruta | **Cerrada para archivos que nunca instaló.** Rechazó los testigos previos y conservó los reemplazos del lanzador y el ícono. Sin `build/aesy-ventana` anotó solo dos sumas y conservó ambos archivos creados después. Las sumas de versiones anteriores tienen otro problema. |
| Media · solo un lado guarda el certificado (PA-1, PA-2) | **Abierta con dos reconexiones superpuestas.** Con una, pasaron los dos órdenes de cierre, las llamadas cruzadas y las 400 combinaciones de la suite. Al perderse la aceptación en vuelo los dos quedaron sin emparejar a los 30 s, como se documentó. |
| Media · repetir la marca vencida (PA-2, PA-3) | **Abierta al reconectar.** Sin cambiar de conexión quedaba 1 ms a los 24.999 ms y el pedido no revivió a los 25.000 ni 50.000. Tras reemplazar la conexión volvió el código original. |
| Media · UDP deja afuera a TCP (LI-1, LI-3) | **Cerrada en la cola del motor.** Con el ejecutor detenido, 64 anuncios del mismo origen usaron un turno. Entraron un TCP y el anuncio válido de otra dirección, se recuperaron los 32 permisos de cada clase y el equipo conocido llegó a TLS. Con 1.000 anuncios y 200 pings medí 37 tareas en cola antes del TCP y llegaron los 200 pings. |
| Media · orden después de `timeout` | **Cerrada en las dos carreras probadas.** En cola, `reject` devolvió `timeout` y no se ejecutó. Si el motor ya lo había tomado, devolvió el resultado real. El tiempo de espera de este segundo caso se detalla abajo. |
| Media · la lista modifica un archivo ajeno | **Abierta.** Instalar y quitar rechazaron el enlace simbólico sin tocar el destino. Un archivo común en el lugar de la lista o un enlace duro todavía se modifica. |
| Baja · vaciado tomado por eco (EN-3) | **Abierta si la primera lectura automática es nula.** El caso X, Y, vacío, Y de 50/100/200/300 ms dio `Apply`. Sin la copia intermedia distinta, la política aún descarta la actualización. |
| Baja · volver a pedir sin `tick` (PA-2) | **Cerrada.** Al vencer el entrante a los 25 s o el saliente a los 30 s, `pair` devolvió verdadero en ese mismo paso. Vi rechazo del anterior y pedido nuevo. |
| Baja · barra del equipo desemparejado (PE-2) | **Cerrada.** Con B disponible, desconecté A y después la mostré en línea sin emparejar. Ambos intentos conservaron el texto y dejaron cero órdenes. Al volver emparejada se pudo enviar. |
| Baja · comilla en HOME | **Cerrada.** Rechazó comilla doble, dólar, barra invertida y acento grave antes de crear la lista. Con espacios y `%f`, validé las siete sumas, el lanzador y la ruta literal ejecutada con `gio launch`. |
| Baja · cartel anterior (PE-1) | **Abierta al desaparecer el equipo.** `Pick` y `reply` ya lo limpian. Al quitar A de la lista, `let_go` borró su borrador y dejó el cartel de A sobre B. |

#### Variantes que mantienen abiertas las anteriores

- **Alta · misma operación, distinto destinatario.** En `NotificationPlugin.kt:40-65,84-88,141-145,150-163`
  y `NotificationPolicy.kt:77-81,95-101,144-146`, sin acceso directo, la igualdad del título y del
  `PendingIntent` alcanza. Android permite al creador [actualizar los extras de la misma operación](https://developer.android.com/reference/android/app/PendingIntent#FLAG_UPDATE_CURRENT).
  En JVM ejecuté `conversation` con sustitutos de los tipos Android y la política real. Al actualizar
  la misma clave y operación de destinatario 1 a 2, se generó un solo número. Consultarlo en el mapa
  activo dio 2. El riesgo requiere que la app distinga a los homónimos por datos que puede cambiar
  sin cambiar la operación. No verifiqué una app que lo haga ni envié una respuesta real.
- **Media · el texto viaja dos veces.** `NotificationPolicy.kt:118-127` cuenta el texto y el
  `ticker` de entrada. `core/src/codec.blood:349-359` vuelve a poner el texto en el `ticker` de salida.
  En dos motores JVM por loopback usé una sola sincronización de 200 avisos sintéticos con 4.096
  caracteres U+0001 en el texto, título de un carácter, sin acciones y con `ticker` vacío.
  Sumé los bytes decodificados de las escrituras en `pending` dentro del manejador, antes de
  `Engine.kt:302-315,352-355`. Superaron los 4.194.304 de `Transport.kt:30,73-82`. El caso necesita
  datos extremos. No medí una desconexión ni agotamiento de memoria.
- **Media · la primera conexión en `Inner` puede no ser la que abre.** En `core/src/core.blood:258-274,362-378`,
  la PC pidió, el teléfono confirmó y la PC recibió la aceptación. A los 6 s dejé otra conexión con
  TLS terminado y la identidad pendiente. A los 7 s completé una segunda reconexión al mismo equipo.
  Al sustituir la original, el pedido pasó al primer saludo y desapareció de la vista sin `Lost`.
  Al vencer ese saludo a los 11 s sí salió `Lost`. A los 120 s solo el teléfono había guardado el
  certificado, con el último enlace abierto, sin mensajes ni temporizadores. Lo reproduje con dos
  nodos del simulador, sin tráfico de plugins. Con otro certificado en el primer saludo no hubo
  traspaso a ese enlace. El correcto mantuvo código y plazo.
- **Media · la marca se pierde al terminar el pedido.** `core/src/core.blood:115-116,258-274,476-480`.
  Dejé vencer el pedido a los 25 s, entregué el rechazo y reemplacé el enlace a los 26 s con el mismo
  certificado. Al estar en `Idle`, no se copia `stamp`. Repetí la marca original a los 26.001 ms.
  El simulador volvió a mostrar el mismo código con 25.000 ms y lo aceptó al confirmar localmente.
  Una aceptación a los 29.999 ms seguida de una reconexión normal conservó los 30 s adicionales sin renovarlos.
- **Media · la lista misma queda sin comprobar.** `instalar.sh:11-17,21-26`. Un archivo ajeno de una
  línea en `$XDG_DATA_HOME/aesy/instalado` terminó con ocho. Con un enlace duro también creció el
  testigo. En otro HOME, `--quitar` sin instalación previa borró el archivo común que estaba ahí.
- **Baja · primer nulo.** `ClipboardPolicy.kt:30-49,63-75`. Recibí X a los 50 ms, leí vacío a los
  200 y recibí X con marca 300. Dio `Ignore`, también al intercalar un envío manual de X a los 100.
  El nulo consume la supresión y conserva `shared`. Confirmado en la política. No comprobé si
  Android entrega primero ese vaciado sin haber avisado de la escritura de X. No salió contenido sensible.
- **Baja · selección automática.** `desktop/src/state.blood:113-129,210-215`. Tras `Pick(A)`, Texto y
  un cartel de permiso, apliqué una lista con solo B antes de que se ocultara el cartel. El texto
  «este equipo» de `desktop/src/view.blood:258` quedó sobre B. No cambió ningún permiso.

#### Hallazgos nuevos confirmados sin pausar un hilo

**Alta · Responder para un equipo ausente puede abrir la respuesta de otro (PE-2).**
En `desktop/src/state.blood:113-118,132-134,155-158,210-215,245`, `turn_to` guarda B aunque no esté y
`reply_of` busca en el equipo que muestra la ventana por defecto. Con solo A y su aviso K/R1, apliqué
`reply(B,K)`, escribí y pulsé Enviar. La única orden fue para **A con R1**. La ventana muestra A.
También hice reaparecer B mientras escribía. Si B presenta la misma clave y el mismo número, el
borrador sigue abierto y la orden va a B. Para esta segunda variante forcé la igualdad de los números,
que Aesy genera como UUID. Con otro número se descarta el borrador.

Confirmé el estado y las órdenes de la ventana. Una vía posible para el evento atrasado es que el aviso
de B salga del historial de 100 al llegar otros 100 silenciosos, siga en el escritorio y luego B se
desempareje y desaparezca. `daemon/src/remote.blood:33-40,90-95` retira al desconectar solo los que
recuerda y `daemon/src/notes.blood:69-73,186-188` permite Responder desde el aviso anterior. No
reproduje esa cadena en un servidor de notificaciones real.

**Media · se admiten dos pedidos para el mismo equipo (PA-3).**
`core/src/core.blood:266-274,371-378,544-552`. En el caso de los dos saludos, con el pedido entrante
oculto en el primero, pedí localmente a los 7.002 ms. `pair` devolvió verdadero. Conté dos enlaces
del mismo ID y certificado con pedidos distintos, uno entrante y otro saliente. Al vencer el primer
saludo recibí `Lost` para ese ID mientras el segundo pedido seguía vigente. No observé que se copiara
un pedido a dos certificados.

**Media · el reloj pide volver inmediatamente sin poder vencer el pedido (PA-2).**
`core/src/core.blood:625-629,647-658`. A los 24 s cerré el enlace con un pedido que vencía a los 25 s.
El nuevo, ya en `Inner`, esperaba la identidad hasta los 29 s. En 4.000 pasos de 1 ms, `tick` no emitió
acciones y `next_tick` devolvió cero en todos. A los 29 s se cerró y cesó la repetición. Eso deja al
daemon sin espera y a Android reprogramando de inmediato (`daemon/src/daemon.blood:237-241,281-287`,
`Engine.kt:303-307`). Medí las decisiones del núcleo, no el uso de CPU.

**Baja · la sincronización puede omitir el aviso más reciente.** `NotificationPolicy.kt:62-63,95-101,118-127`.
Publiqué 120 avisos de 4.096 caracteres y actualicé el primero con texto y hora nuevos. La tanda
incluyó 113, desde el octavo hasta el último, y omitió el recién actualizado. El mapa sigue ordenado
por primera inserción. Afecta a quien se conecta después de esa actualización.

**Baja · un aviso obsoleto borra Texto aun sin cambiar de equipo.** `desktop/src/state.blood:155-158,210-217`.
Con Texto abierto para A y un borrador, recibí `reply` de A para un aviso que ya no admitía respuesta.
Se vació el campo antes de comprobar el aviso. Solo quedó el mensaje de que ya no acepta respuestas.

**Baja · la lista acumula sumas anteriores.** `instalar.sh:12-15,23-24,36-41`. Instalé dos versiones
distintas del testigo `aesy`. Quedaron 14 entradas. Restauré a mano la primera versión encima de la
segunda y `--quitar` la borró porque coincide con una suma histórica. El caso requiere restaurar
exactamente una versión que el script ya había instalado.

**Baja · no se puede actualizar ni quitar con la lista anterior.** `instalar.sh:12,21-27,36-41`.
Instalé con el script de `603ec11` y los mismos testigos. El actual rechazó el primer binario.
`--quitar` dejó los siete archivos, borró la lista de rutas y la siguiente instalación volvió a fallar.
No se puede deducir de esa lista si el contenido cambió.

#### Pausas forzadas, límites y verificaciones

- En `Engine.kt:157-189,287-323` frené `acquireWorkLock` después de tomar la orden. Con plazo de
  100 ms el llamador seguía esperando a los 600 ms. Liberé la barrera y recibí éxito con el equipo
  desemparejado. El segundo `await` no tiene límite si `step` nunca vuelve. El `finally` libera al
  terminar, incluso por excepción. No encontré un bloqueo permanente reproducible en el servicio.
- En `NotificationPlugin.kt:40-65,87-88` ambos caminos toman primero `active` y después la política.
  En JVM detuve la publicación entre actualizar la política y el mapa, dentro del monitor. La consulta
  de R2 quedó bloqueada y al soltarla obtuvo el aviso nuevo. Los envíos al motor y la ejecución de
  la respuesta ocurren fuera del monitor. No encontré espera circular con el motor.
- Leí el XML de `mobile/modules/aesy/android/src/main/AndroidManifest.xml:78-107`. Las dos actividades
  declaran `taskAffinity=""` y se excluyen de recientes. Solo `ShareActivity` está exportada entre
  las dos. [La afinidad vacía](https://developer.android.com/guide/topics/manifest/activity-element#aff)
  evita heredar la de Aesy. Por sí sola no exige tarea nueva cuando el llamador no la pide.
- En una copia temporal de HEAD, con Blood 0.0.26 y Clang 22, pasaron `core` 66, `model` 3, `desktop`
  12, `daemon` 5 y Blood Native 12. Pasaron `test.sh` y `test-touchpad.sh` con la entrada cerrada,
  incluidas 20.000 secuencias. Repetí los casos adicionales en `/tmp` con el simulador, JVM, loopback,
  HOME y XDG descartables, binarios testigo, `systemctl` y `xdg-user-dir` falsos. No usé teléfono ni
  emulador. No verifiqué la navegación real entre tareas, la barra de estado ni la entrega a otra app.

### Qué se hizo con la segunda comprobación

Era la tercera vuelta sobre las mismas tres piezas, así que se replantearon (`docs/DECISIONES.md`, «Cada dato con su
dueño»).

| Falla | Resultado |
|---|---|
| Alta: misma operación de respuesta, distinto destinatario | **Límite aceptado** y anotado en PE-2. Hace falta una app sin accesos directos que reutilice el aviso y la orden para dos personas con el mismo nombre: Android no da nada para distinguirlas. |
| Alta: responder para un equipo ausente abre la respuesta de otro | Corregida: el borrador lleva el equipo adentro y el aviso se busca en ese equipo. |
| Media: dos saludos superpuestos | Corregida en la raíz: el pedido ya no se pasa entre conexiones. 400 órdenes al azar con hasta tres llamadas encimadas; el `core` anterior falla en el intento 59. |
| Media: dos pedidos para el mismo equipo | Corregida: hay uno por certificado, y la simulación lo comprueba en cada paso. |
| Media: el reloj da vueltas sin vencer el pedido | Corregida: los pedidos vencen aunque su conexión no esté abierta. Prueba con los tiempos del informe. |
| Media: la marca se pierde al terminar el pedido | **Regla retirada** (PA-3): no protegía de nada que el otro equipo no pudiera hacer con una marca nueva. |
| Media: el texto viaja dos veces | Corregida: se cuentan los bytes ya codificados, con las dos copias. |
| Media: la lista del instalador sin comprobar | Corregida: lleva encabezado, se reemplaza entera y sin él no se usa. |
| Baja: la tanda omite el aviso recién actualizado | Corregida: el que cambia pasa a ser el más nuevo. |
| Baja: un aviso obsoleto borra lo escrito | Corregida: solo avisa. |
| Baja: cartel de A sobre B | Corregida: los carteles dicen el nombre del equipo. |
| Baja: la lista acumula sumas; lista de una versión anterior | Corregidas: guarda solo la versión actual. La lista anterior no salió nunca de esta rama. |
| Baja: el primer vaciado del portapapeles | **Queda.** Con la app en segundo plano Android avisa del cambio y entrega vacío: ese es el eco de lo que copió Aesy. Tomarlo como vaciado mostraría el globo de copiado en cada reconexión. |

Al probar en el emulador aparecieron además, y se corrigieron: avisos con `com.ejemplo` en vez del nombre de la app, la
importancia leída de un canal equivocado, los avisos viejos saltando de nuevo al prender la PC, y nada de batería,
colores ni avisos si el teléfono volvía antes de que la PC notara su ausencia. El instalador tiene su prueba:
`pruebas/instalador.sh`.

### Tercera comprobación (Astra), incompleta

Un filtro de seguridad de OpenAI la cortó a los tres minutos, antes del informe. No se volvió a lanzar ni se reformuló el
pedido (`docs/DECISIONES.md`). **Los puntos 1 a 10 del encargo no quedan aprobados.** Antes de cortarse corrió todas las
pruebas de `etapa-1` sin fallas (`core` 71, `model` 5, `desktop` 14, `daemon` 4, app 14, JVM, archivos, convivir, otro
usuario, instalador y velocidad: 94 de 95, 374 de 380 y 730 de 760 Mbit/s) y dejó cuatro casos comprobados. Se
verificaron en el código y se corrigieron, cada uno con su prueba:

| Falla | Qué le pasaba a una persona | Corrección |
|---|---|---|
| `Engine.sendPacket` se rinde a los 2 s, pero el paquete sale igual después | La app dice «no salió», se manda de nuevo y llega dos veces | Quien se cansa de esperar se queda con el paquete: ya no sale |
| La tanda de avisos no cuenta `ticker` cuando es lo único que hay | Con 200 avisos así, 9,8 MB contra un tope de 2: la conexión se corta al entrar | Se cuenta lo que se muestra |
| Un aviso que solo trae `ticker` cambia y la PC no se entera. Tampoco si deja de poder descartarse | Se ve el texto viejo | Se manda de nuevo, sin volver a sonar en el segundo caso |
| Descartar una app deja abierta la respuesta que se escribía, sin campo a la vista | Lo escrito queda escondido | Se cierra, y si había algo escrito lo dice |
