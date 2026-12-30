# Informe: `linux/pulse` (`aesy.pulse`)

Cliente en Blood del protocolo nativo de PulseAudio/PipeWire, **sin E/S ni sockets** (`caps: []`).
Entran bytes por `Pulse.feed` y salen bytes por `Pulse.take`. La sonda de solo lectura vive aparte en
`linux/pulse/probe/` (`caps: [.Net, .Env, .Stdio, .Fs]`, `ffi: Ffi {}`).

## Fuente de cada constante

| Constante | Valor | Fuente verificada |
|---|---|---|
| `PROTOCOL_VERSION` | `35` (sin flags SHM `0x80000000` ni memfd `0x40000000`) | `/usr/include/pulse/version.h` (`PA_PROTOCOL_VERSION`) y `src/pulsecore/protocol-native.c` |
| `VOLUME_NORM` / `VOLUME_MAX` | `65536` / `98304` (`65536 * 3 / 2`) | `/usr/include/pulse/volume.h` (`PA_VOLUME_NORM = 0x10000U`) y tope pedido por la tarea |
| `FRAME_HEADER_LEN` / `CHANNEL_COMMAND` | `20` bytes (5 × `u32` BE) / `0xffffffff` | `src/pulsecore/pstream.c` (`PA_PSTREAM_DESCRIPTOR_MAX = 5`) |
| `CMD_ERROR` / `CMD_REPLY` | `0` / `2` | `src/pulsecore/native-common.h` |
| `CMD_AUTH` / `CMD_SET_CLIENT_NAME` | `8` / `9` | `src/pulsecore/native-common.h` |
| `CMD_GET_SERVER_INFO` / `CMD_GET_SINK_INFO_LIST` | `20` / `22` | `src/pulsecore/native-common.h` |
| `CMD_SUBSCRIBE` / `CMD_SUBSCRIBE_EVENT` | `35` / `66` | `src/pulsecore/native-common.h` |
| `CMD_SET_SINK_VOLUME` / `CMD_SET_SINK_MUTE` / `CMD_SET_DEFAULT_SINK` | `36` / `39` / `44` | `src/pulsecore/native-common.h` |
| `CMD_CREATE_PLAYBACK_STREAM` / `CMD_DELETE_PLAYBACK_STREAM` / `CMD_DRAIN_PLAYBACK_STREAM` | `3` / `4` / `12` | `src/pulsecore/native-common.h` |
| `CMD_REQUEST` / `CMD_PLAYBACK_STREAM_KILLED` | `61` / `64` | `src/pulsecore/native-common.h` |
| `SAMPLE_S16LE` / `CHANNEL_POS_MONO` | `3` / `0` | `/usr/include/pulse/sample.h` y `/usr/include/pulse/channelmap.h` |
| `SUB_MASK_SINK` / `SUB_MASK_SERVER` | `0x0001` / `0x0080` | `/usr/include/pulse/def.h` |
| `SUB_FACILITY_MASK` / `SINK` / `SERVER` | `0x000f` / `0x0000` / `0x0007` | `/usr/include/pulse/def.h` |
| `TAG_*` (`t`, `N`, `L`, `B`, `R`, `r`, `a`, `x`, `1`, `0`, `T`, `U`, `m`, `v`, `P`, `V`, `f`) | ASCII exactos | `src/pulsecore/tagstruct.h` |
| Orden de campos de `GET_SERVER_INFO` y `GET_SINK_INFO_LIST` | v8..v35 | `src/pulsecore/protocol-native.c` (`sink_fill_tagstruct`, `command_get_server_info`) |

## Decisiones y ajustes respecto a la API sugerida

- **Sin memoria compartida ni memfd:** se anuncia versión `35` con los dos bytes altos en cero.
- **Estado `is_default`:** además de `GET_SINK_INFO_LIST`, cada refresco pide `GET_SERVER_INFO` para
  conocer la salida predeterminada y marcar `Sink.is_default`.
- **Ráfaga de avisos:** una sola bandera `refresh_queued` asegura como máximo una ronda pendiente
  por vez (`GET_SERVER_INFO` + `GET_SINK_INFO_LIST`), aunque lleguen decenas de `SUBSCRIBE_EVENT`.
- **Balance de volumen:** `scale_channels` conserva la proporción respecto al canal máximo y acota
  cada canal a `0x7fffffff` antes de multiplicar en `u64`, evitando desbordes si el servidor devuelve
  un valor cercano a `u32::MAX`. El tope al escribir es `98304` (150 %).
- **Límites antes de reservar memoria:** paquete 1 MiB, 256 salidas, 32 canales, texto 4 KiB,
  1024 propiedades, 256 puertos, 256 formatos. Todo error de formato devuelve `Broken`.
- **Campos futuros al final:** las respuestas de `AUTH`, `SET_CLIENT_NAME`, `SUBSCRIBE`,
  `GET_SERVER_INFO` y `SUBSCRIBE_EVENT` no exigen EOF estricto e ignoran bytes extra al final. En
  `GET_SINK_INFO_LIST` PulseAudio concatena salidas sin contador ni terminador; con versión negociada
  35 solo existen campos hasta v35.
- **Sonda separada:** `linux/pulse/probe/` se agregó como miembro en `workspace.blood` (como
  `spikes/a-tls`) porque Blood exige que las dependencias locales sean miembros del workspace.
- **Reproducción corta (`play`, `hush`, `playing`, `chime`):** `CREATE_PLAYBACK_STREAM` anuncia
  mono, 48000 Hz, S16LE, salida predeterminada, `media.role=event` y `application.name` (sin nombres
  de equipos). Solo se envían bloques por el canal del flujo cuando el servidor pide bytes (`missing`
  inicial o `REQUEST`), acotando el acumulado a `256 KiB` (`MAX_REQUEST_PENDING`). Con `repeat`
  vuelve al inicio hasta `hush`; sin `repeat`, al terminar envía `DRAIN_PLAYBACK_STREAM` y al
  recibir respuesta envía `DELETE_PLAYBACK_STREAM`. Un `PLAYBACK_STREAM_KILLED` del flujo propio
  pone `playing` en `false` sin cortar la sesión. `chime()` genera 0,9 s con senos por serie de
  Taylor (porque `std.math` no expone `sin`) y envolvente suave.

## Qué se midió

- `blood --json check`: `ok: true`, 0 errores en los 12 paquetes del workspace.
- `blood test linux/pulse`: `19` pruebas pasadas, `0` falladas, `0` rechazadas.
- `blood test linux/pulse --fuzz 60s -k 'fuzz'` (2 pruebas × 60 s en VM, incluyendo `REQUEST` y
  `PLAYBACK_STREAM_KILLED`):
  - `fuzz pulse feed never panics`: `150294` casos, `17` en corpus, `277` aristas, `0` fallos.
  - `fuzz tag reader and frame decoder never panic`: `226079` casos, `67` en corpus, `306` aristas, `0` fallos.
- `./linux/pulse/test.sh` (solo lectura contra PipeWire real en `$XDG_RUNTIME_DIR/pulse/native`):
  `3` salidas (`audiorelay-virtual-mic-sink`, `audiorelay_Speaker`,
  `alsa_output.pci-0000_00_1f.3.analog-stereo`) coinciden exactamente en `index`, `name`, `volume`,
  `muted` e `is_default` con `pactl -f json list sinks` y `pactl get-default-sink`.

## Qué no se probó

- Enviar `set_volume`, `set_muted`, `set_default` ni `play` contra el servidor real (prohibido en la
  tarea). Solo se probaron contra el servidor falso sin E/S en `pulse_tests.blood` y
  `playback_tests.blood`.
- Un servidor PulseAudio real distinto de PipeWire (por ejemplo PulseAudio 15/16/17).
- Autenticación con cookie distinta de cero en un servidor remoto por TCP.
