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
