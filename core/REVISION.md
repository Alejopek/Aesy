# Revisión adversarial de `core/` y fuzzing de lectores

La hizo Antigravity (Gemini Helium). Esta tabla es la respuesta de quien escribió `core/`, después de
comprobar cada hallazgo.

| Hallazgo | Decisión |
|---|---|
| H-1 | Corregido. `Core.coded` exige la conexión y la marca de tiempo del pedido. El daemon calcula en el acto y no era explotable, pero otro que llame a `core` podría no hacerlo |
| H-2 | Corregido. Un reloj monótono no retrocede, pero el costo de cubrirlo es cero |
| H-3 | No se cambia. Desborda después de 584 millones de años encendido |
| H-4 | No se cambia. Con el reloj en 0 el código sigue atado a las dos claves y a la marca que ven ambos lados |
| H-5 | No se cambia. Pedir la confirmación de una confirmación no significa nada |
| H-6 | No se cambia. Algunos clientes mandan enteros como `3.0`, y truncar no abre nada |
| H-7 | No se cambia. Los clientes de la versión 8 mandan `phone` |
| H-8 | Corregido. Sin nombre se rechaza, como los clientes oficiales |
| H-9 | No se cambia. Quien llama lee de a 64 KiB como máximo |

Lo que sigue es el informe original.

Revisión independiente de `core/src/` (commit base de la rama `Alejopek/revision-core`) contrastada contra `docs/AMENAZAS.md`, `docs/DECISIONES.md` y los clientes oficiales de KDE Connect en `/tmp/aesy-ref/kde` y `/tmp/aesy-ref/android`.

No se modificó ningún archivo existente de `core/`. Se agregaron únicamente `fuzz_tests.blood` y este informe.

## Resumen por severidad

| Severidad | Cantidad | Hallazgos |
|---|---|---|
| Alta | 1 | `Core.coded` no correlaciona la huella con el enlace ni el pedido actual (PA-1, ID-3) |
| Media | 3 | Underflow de `u64` en `Recent.admit` si `now.mono` retrocede; overflow de `u64` en sumas a `now.mono`; `wall == 0` acepta `timestamp: 0` (PA-2) |
| Baja | 5 | `InputDone` con `sendAck: true` pierde `ack` al codificar; `int()` trunca floats en lugar de rechazarlos; `device_kind` ignora `"smartphone"`; `parse_identity` acepta `deviceName` vacío; `rx.push_bytes` reserva antes de verificar `max` |

---

## Hallazgos

### [Alta] H-1 — `Core.coded` acepta huellas viejas y puede emparejar con un código que no corresponde al certificado ni a la marca de tiempo (PA-1, ID-3)

- **Archivo:** `core/src/core.blood:441-446` (junto con `ask_code` en `436-439`).
- **Verificación:** **Ejecutado** (`POC PA-1: coded atrasado pisa codigo en pedido cruzado` y `POC PA-1 ID-3: coded atrasado de enlace previo pisa enlace nuevo con otro certificado` en `core/src/fuzz_tests.blood`).
- **Causa:** `Action.Code` solo lleva `id` e `input`, y `Core.coded(id, digest)` solo busca `c.open_at(id)` y verifica que `pairing != .Idle`. No valida a qué enlace (`link`) ni a qué generación/marca de tiempo (`seconds`) pertenece el hash.
- **Secuencia que lo reproduce (A — pedido cruzado):**
  1. Se llama `pair(at(0), PHONE)`: `Core` emite `.Code { id, input(T1) }`.
  2. Antes de que llegue `coded`, el par envía `{"pair":true,"timestamp":T2}` con `T2 > T1` válido. `Core` borra `code = ""` y emite un segundo `.Code { id, input(T2) }`.
  3. Llega tarde `coded(PHONE, digest(input(T1)))`. `Core` guarda `code(T1)` sobre el estado `Ours { seconds: T2 }`.
  4. `confirm(at(2), PHONE, code(T1))` devuelve `true` y empareja con la marca `T2`.
- **Secuencia que lo reproduce (B — reemplazo de enlace con otro certificado):**
  1. Se llama `pair(at(0), PHONE)` sobre `link1` (certificado `GOOD`). `Core` emite `.Code`.
  2. Se cierra `link1` y se abre `link2` no emparejado con el mismo ID y certificado `BAD`, que inicia un pedido de emparejamiento.
  3. Llega la huella atrasada del `link1` (`GOOD`) y `Core` la asigna a `link2` (`BAD`).
  4. `confirm` empareja y guarda `c.devices[0].cert == BAD`.
- **Arreglo más chico:** Agregar `seq: u64` (monótono por `Core`) a `Link` y a `Action.Code { id, seq, input }`, y exigirlo en `Core.coded(id, seq, digest)`. `ask_code` incrementa `seq`; `coded` descarta cualquier respuesta cuyo `seq` no coincida con el del enlace abierto actual.

### [Media] H-2 — `Recent.admit` hace trap por underflow de `u64` si `now.mono` retrocede

- **Archivo:** `core/src/core.blood:129`.
- **Verificación:** **Solo leído** (no se agregó como prueba que falle para mantener `blood test core` en verde; `now.mono - e.1` no está protegido con `if now.mono >= e.1` ni con `saturating_sub`, y Blood chequea aritmética en runtime).
- **Secuencia que lo reproduce:**
  1. Llamar `announced(Now { mono: 1000, wall: W }, "10.0.0.2", id_bytes)` (o `accepted`).
  2. Llamar `announced(Now { mono: 999, wall: W }, "10.0.0.2", id_bytes)`.
  3. `now.mono - e.1` (`999 - 1000`) hace trap.
- **Arreglo más chico:** `r.seen.retain { e => now.mono >= e.1 && now.mono - e.1 < RETRY_MS }`.

### [Media] H-3 — Sumas sin saturar sobre `now.mono` pueden hacer trap por overflow de `u64`

- **Archivo:** `core/src/core.blood:178, 285, 340, 408, 423, 479, 563`.
- **Verificación:** **Solo leído** (inspección directa de `now.mono + HANDSHAKE_MS`, `BEAT_MS`, `ASK_MS`, `ANSWER_MS`, `BEAT_GRACE_MS`).
- **Arreglo más chico:** Reemplazar por `std.u64.saturating_add(now.mono, X)`. (Nota: `next_tick` en `core.blood:588` ya protege su resta con `if at > now.mono { at - now.mono } else { 0 }`.)

### [Media] H-4 — `now.wall == 0` hace que `clocks_agree` acepte `timestamp: 0` (PA-2)

- **Archivo:** `core/src/core.blood:430-433` y `478`.
- **Verificación:** **Ejecutado** (`POC reloj: wall en 0 acepta timestamp 0` en `core/src/fuzz_tests.blood`).
- **Causa:** Si el reloj de pared del equipo está en 0 (RTC sin inicializar), `ours = 0` y `clocks_agree` acepta cualquier marca entre `0` y `1800`; además `pair()` emite `timestamp: 0`.
- **Arreglo más chico:** En `clocks_agree` (y en `pair()`), exigir `ours > 0` (o un mínimo razonable, p. ej. `>= CLOCK_SLACK_S`).

### [Baja] H-5 — `kdeconnect.mousepad.echo` con `isAck: true` y `sendAck: true` no sobrevive ida y vuelta

- **Archivo:** `core/src/codec.blood:194` y `320`.
- **Verificación:** **Ejecutado** (`POC compatibilidad: InputDone con sendAck no sobrevive ida y vuelta` en `core/src/fuzz_tests.blood`).
- **Causa:** `parse_message` usa `parse_input(b)` que lee `sendAck: true` en `Input.ack`, pero `write_body` para `.InputDone` no escribe `sendAck`, así que al volver a leer queda `ack: false`.
- **Arreglo más chico:** En `parse_message` para `kdeconnect.mousepad.echo`, forzar `ack: false` en el `Input` devuelto.

### [Baja] H-6 — `int()` trunca números de punto flotante arbitrarios en lugar de rechazar no enteros

- **Archivo:** `core/src/codec.blood:9-14`.
- **Verificación:** **Ejecutado** (`POC codec: float truncado en payloadSize y currentCharge` en `core/src/fuzz_tests.blood`).
- **Secuencia que lo reproduce:** `"payloadSize": -1.5` se trunca a `-1` (y se interpreta como transferencia sin tamaño conocido); `"currentCharge": 50.9` se trunca a `50`.
- **Arreglo más chico:** Comprobar `f == f.trunc()` (o equivalente) antes de aceptar un `f64` como entero.

### [Baja] H-7 — Diferencia con KDE Connect desktop: `deviceType: "smartphone"` se mapea a `"desktop"`

- **Archivo:** `core/src/wire.blood:80-86` (vs `/tmp/aesy-ref/kde/core/deviceinfo.h:33`).
- **Verificación:** **Ejecutado** (`POC compatibilidad: smartphone se mapea a desktop` en `core/src/fuzz_tests.blood`).
- **Arreglo más chico:** Tratar `"smartphone"` igual que `"phone"` en `device_kind`.

### [Baja] H-8 — Diferencia con los clientes oficiales: `parse_identity` acepta `deviceName: ""`

- **Archivo:** `core/src/wire.blood:105` (vs `deviceinfo.h:181` y `DeviceInfo.kt:112`, que exigen nombre no vacío tras filtrar).
- **Verificación:** **Ejecutado** (`POC compatibilidad: deviceName vacio es aceptado` en `core/src/fuzz_tests.blood`).
- **Arreglo más chico:** Si se quiere alinear con los clientes oficiales, rechazar `name.is_empty()` en `parse_identity`.

### [Baja] H-9 — `Core.received` agrega `bytes` a `rx` antes de comprobar el límite `max` (LI-1)

- **Archivo:** `core/src/core.blood:283-294`.
- **Verificación:** **Solo leído**. Si quien llama pasa un slice mayor que `MAX_IDENTITY` (o `MAX_PACKET`), `rx.push_bytes(bytes)` copia todo antes de que `take_line` lo descarte con `.TooLong`. En la práctica está acotado por el buffer de lectura del caller.
- **Arreglo más chico:** Rechazar de entrada si `c.links[first].rx.len() + bytes.len > max` cuando `bytes` no contiene `\n` antes de `max`.

---

## Notas de compatibilidad revisadas (sin problema)

- **Roles TLS:** Quien llama por TCP inicia TLS como servidor (`server: true` en `core.blood:210`) y quien atiende inicia como cliente (`server: false` en `core.blood:315`). Coincide con `lanlinkprovider.cpp:381, 567` y `LanLinkProvider.kt`.
- **`targetProtocolVersion` como texto:** `wire.blood:112` acepta `"8"` además de `8`, compatible con Android (`LanLinkProvider.kt:264`).
- **`targetDeviceId` y `targetProtocolVersion` al atender:** `core.blood:307` los exige presentes (los clientes oficiales en `lanlinkprovider.cpp:526-535` y `LanLinkProvider.kt:184-190` los validan solo si están presentes, aunque ambos clientes v8 los envían al conectar). Es más estricto sin romper v8 oficial.
- **Orden de claves en `verification_input`:** `wire.blood:120-127` concatena la clave pública mayor primero (orden lexicográfico sin signo) y luego la marca de tiempo en texto decimal (`push_u64` confirmado con `blood show --docs std.bytes.Bytes.push_u64`). Coincide con `PairingHandler.kt:247-266`.

## Partes que están bien

- **Frontera de autenticación (`paired_at`, ID-1, ID-3, NA-1..NA-4):** `paired_at` se exige de forma consistente antes de procesar o enviar mensajes, antes de desemparejar (`pair:false`) y antes de devolver certificado/host en `channel`. Los saludos concurrentes no desplazan a una conexión abierta con distinto certificado (`introduce` en `core.blood:333`) y revalidan `pinned` tras `secured` (`core.blood:324-329`).
- **Permisos (PE-1, PE-2):** `DEFAULT_ALLOWED = 0b1101010111` deja apagados `Files` (8), `Clipboard` (32) e `Input` (128), y encendidos los otros 7, coincidiendo con `docs/DECISIONES.md`. La revisión se hace en un único punto al recibir (`core.blood:377`) y al enviar (`core.blood:532`).
- **Límites de tablas y conexiones (LI-3):** `Recent.admit` corta en `MAX_RECENT = 256` sin crecer; `has_room` limita a 32 invitados y 4 por host; `impostors` solo agrega IDs ya presentes en `devices` (`<= 64`).
- **`next_tick`:** Todos los plazos devueltos por `next_tick` se consumen con `>=` en `tick` (cierre por timeout, fin de emparejamiento, cierre por silencio o armado de `answer_by` 15 s adelante). Con `now.mono` monótono y lejos de `u64::MAX`, no gira en vacío devolviendo `0` para siempre.
- **`safe_name` y `clean_line`:** Ninguna violación encontrada en 135 439 y 39 784 ejecuciones de fuzzing respectivamente.

---

## Resultados del fuzzing

Cada prueba se corrió con `blood test core -k '<nombre>' --fuzz 60s` (VM de Blood 0.0.26, `BLOOD_CC=/usr/lib/llvm22/bin/clang`). Nota: `blood test` se serializa sobre la caché de query-v2, por lo que las ejecuciones lanzadas en paralelo (tope 4) completaron en orden sin solapar la medición de 60 s cada una.

| Prueba | Resultado | Casos | Corpus | Aristas |
|---|---:|---:|---:|---:|
| `fuzz parse_identity` | pass | 59 095 | 262 | 2 128 |
| `fuzz Core.received en cada etapa` | pass | 14 432 | 211 | 3 009 |
| `fuzz announced` | pass | 6 560 | 135 | 2 778 |
| `fuzz decode_devices` | pass | 13 771 | 153 | 2 956 |
| `fuzz safe_name` | pass | 135 439 | 49 | 254 |
| `fuzz clean_line` | pass | 39 784 | 27 | 205 |
| `fuzz parse_message roundtrip` | pass | 102 436 | 342 | 2 984 |
| **Total** | **7/7 pass** | **371 517** | — | — |

En `fuzz parse_message roundtrip` se excluye únicamente la excepción conocida H-5 (`InputDone` con `sendAck: true`), probada aparte en `POC compatibilidad: InputDone con sendAck no sobrevive ida y vuelta`.

## Verificación final

- `blood --json check core`: `ok: true`, `diagnostics: []`.
- `blood test core`: 56/56 pruebas en verde (42 originales + 7 de fuzzing con semillas base + 7 PoCs).
- No se probó: comportamiento de `Recent.admit` con `now.mono` decreciente en tiempo de ejecución (H-2) ni overflow de `now.mono + X` (H-3) para no incluir pruebas que hagan trap en la suite; solo lectura.
