# Informe: `linux/mpris` (`aesy.mpris`)

Cliente MPRIS en Blood sobre `aesy.dbus` y `aesy.core`, **sin E/S ni reloj** (`caps: []`).
No abre sockets: recibe `aesy.dbus.Message` y la hora `now_ms: u64`, escribe llamadas en
`aesy.dbus.Bus` y emite `Event.Players` y `Event.Changed(aesy.core.Player)`.

## Decisiones

- **Descubrimiento y nombres:** `Mpris.start` registra 3 reglas `AddMatch` (`NameOwnerChanged`,
  `PropertiesChanged`, `Seeked`) y pide `ListNames`. Solo sigue nombres `org.mpris.MediaPlayer2.*`
  ignorando `org.mpris.MediaPlayer2.playerctld`. El nombre visible usa `Identity` (o el sufijo del
  bus); si se repite agrega ` (2)`, ` (3)`, etc.
- **Dueños y señales:** `NameOwnerChanged` solo se acepta si `message.sender == "org.freedesktop.DBus"`.
  Si un nombre conocido pasa directo a otro dueño no vacío, se borra su estado viejo y se vuelve a
  pedir todo. `PropertiesChanged` y `Seeked` solo se aceptan si `message.sender` coincide con el
  nombre único (`owner`) conocido del reproductor (obtenido por `GetNameOwner` o
  `NameOwnerChanged`). Si una señal trae propiedades invalidadas, se vuelve a pedir
  `Properties.GetAll` de esa interfaz.
- **Cambios parciales y tipos hostiles:** `Changed` contiene solo los campos que cambiaron respecto
  al estado guardado, y no se emite si nada cambió. Cuando llega `Metadata`, reemplaza al anterior
  entero: los campos ausentes (`title`, `artist`, `album`, `track_id`) se limpian a `""` (y emiten
  `""` en el delta si antes tenían valor) y `length` pasa a `.None`. Si cambian `track_id`, `title`
  o `length` sin que el mismo mensaje traiga `Position`, la posición pasa a `0` y se vuelve a pedir
  `Properties.GetAll` (salvo que la actualización venga ya de `GetAll`). `read_bool_prop` elimina la
  repetición de los cinco booleanos de capacidad. `mpris:length` acepta `int64`, `uint64`, `int32`,
  `uint32` o `double` (µs → ms). `xesam:artist` une listas con `", "`. La carátula no se lee. Todo
  texto se recorta a `1024` bytes, los reproductores a `32` y los pedidos pendientes a `256`. Los
  valores de tipo inesperado se ignoran sin cortar la sesión.
- **Posición:** `compute_position` suma `(now_ms - pos_at_ms) * rate` mientras `playing` es `true`,
  acotando `rate` a `16.0` y el resultado al largo conocido (`length_ms`) sin desbordar.
- **Controles:** `Play`, `Pause`, `PlayPause`, `Stop`, `Next`, `Previous`, `Seek(µs)`,
  `SetPosition(trackid, µs)` y `Volume`, `Shuffle`, `LoopStatus` vía `Properties.Set`, respetando
  `CanControl`, `CanPlay`, `CanPause`, `CanGoNext`, `CanGoPrevious` y `CanSeek`.
- **Sonda aislada:** `linux/mpris/probe/` se ejecuta en `linux/mpris/test.sh` contra un
  `dbus-daemon` privado con un reproductor falso escrito con `aesy.dbus` en otro proceso.

## Qué se midió

- `blood --json check`: `ok: true`, `0` errores en los `14` paquetes del workspace.
- `blood test linux/pulse` (tras el arreglo de `hush` con creación en vuelo, commit `f3b1df5`):
  `20` pruebas pasadas, `0` falladas.
- `blood test linux/mpris`: `8` pruebas pasadas, `0` falladas (incluye `verify.property` de
  posición con `200` intentos y regresiones de reemplazo de `Metadata`, reinicio de posición al
  cambiar tema y validación de `NameOwnerChanged`).
- `blood test linux/mpris --fuzz 60s -k 'fuzz'`: `8278` casos, `111` en corpus, `1828` aristas,
  `0` fallos.
- `./linux/mpris/test.sh` (contra `dbus-daemon` privado): `fake-player: FAKE_OK`,
  `client: CLIENT_OK` (descubrimiento, metadatos, `Pause` y `Volume(42)`).

## Qué no se probó

- El bus de la sesión real ni reproductores reales del usuario (prohibido en la tarea).
- Carátulas (`mpris:artUrl`), explícitamente fuera de alcance.
- Respuestas reales con más de 32 reproductores simultáneos (solo protegido por constante y lógica
  de tope).
