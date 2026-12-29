# Revisión independiente de `aesy.tls` y `spikes/a-tls`

Fecha: 2026-12-29
Rama: `Alejopek/revision-a`
Alcance revisado: `native/tls/tls.blood`, `native/tls/package.blood`, línea de `notBefore` en `native/tls/aesy_tls.c`, y todo `spikes/a-tls/`.
No se modificó código fuente; este informe solo documenta hallazgos.

## Resumen

No se encontraron fallos críticos ni altos que permitan aceptar un certificado distinto al fijado, saltar `same_device`, usar un handle después de liberarlo o dejar que Blood libere un buffer mientras C lo usa. Los hallazgos son medios y bajos: desajustes con `docs/AMENAZAS.md` (LI-1, PA-4, NA-3, LO-1, LI-3, PA-2/PA-3), detalles menores en el binding/spike, y brechas reales de cobertura en las pruebas (6 mutaciones sobrevivieron en `blood test` y 3 en `telefono_falso.py`).

## Qué ejecuté vs qué solo leí

### Ejecutado
- `blood test` en la raíz: **11/11 pasaron** (`passed=11 failed=0`).
- `cd spikes/a-tls && mkdir -p build && blood build spike.a.main -o build/aesy-a && python3 -I telefono_falso.py build/aesy-a`: **todas las verificaciones OK** (salida 0).
- Consultas a la toolchain fijada (`v0.0.26`): `blood guide ffi`, `blood guide traps`, `blood show --docs` (`std.json.Value.parse_bytes`, `std.json.decode_bytes`, `std.bytes.find_byte`, `std.bytes.Bytes.consume`, `std.sys.Fs.open`, `std.sys.Fs.exists`, `std.sys.Fs.write_atomic`, `std.sys.Net.recv_upto`, `std.sys.Net.send_from`, `std.sys.Net.accept_nonblocking`, `std.sys.Clock.wall`, `std.sys.OpenHow`, `std.json.MAX_DEPTH`, `std.json.MAX_VALUE_DEPTH`).
- Pruebas por mutación en copias temporales aisladas (sin tocar el repositorio):
  - 10 mutaciones en `spikes/a-tls/src/protocol.blood` ejecutadas con `blood test`.
  - 2 mutaciones en `native/tls/tls.blood` ejecutadas con `blood test`.
  - 7 mutaciones en `spikes/a-tls/src/` compiladas y ejecutadas con `telefono_falso.py`.

### Solo leído
- `native/tls/aesy_tls.c` (revisión acotada a la línea 140, `notBefore`), `native/tls/aesy_tls.h`, `native/tls/package.blood`.
- `docs/AMENAZAS.md` y `spikes/a-tls/evidencia/telefono-real.txt`.
- No se ejecutó `aesy-a` contra un teléfono real ni sin `127.0.0.1:9`. No se usó `adb` ni `pkill`.

## Hallazgos

### Media

1. **LI-1: `std.json.Value.parse_bytes` permite profundidad 128 en lugar de 16 y no acota capacidades a 256**
   - Archivo: `spikes/a-tls/src/protocol.blood:42` y `spikes/a-tls/src/protocol.blood:84`.
   - Evidencia: `blood show std.json.MAX_DEPTH` devuelve `128`. `parse_identity` y `parse_packet` no validan profundidad antes de parsear, y `parse_identity` no comprueba la cantidad de elementos en `incomingCapabilities` / `outgoingCapabilities`. El tamaño total queda acotado a `MAX_IDENTITY` (8 KiB) y `MAX_PACKET` (64 KiB), así que no hay agotamiento de memoria grave, pero se aparta de la regla LI-1.
   - Reproducción: pasar a `parse_identity` o `parse_packet` un JSON con 17 niveles de anidamiento (p. ej. `{"a":` repetido 17 veces, dentro de 8 KiB) o un `deviceName` válido con 300 capacidades de 1 carácter.
   - Arreglo más chico: antes de `parse_bytes`, correr un escáner lineal de profundidad (límite 16) que no reserve memoria, y en `parse_identity` rechazar si `incomingCapabilities`/`outgoingCapabilities` existen como array y superan 256 elementos.

2. **PA-4: `clean_name` no filtra controles bidireccionales Unicode ni separadores de línea**
   - Archivo: `spikes/a-tls/src/protocol.blood:68`.
   - Detalle: `c < 0x20 || (c >= 0x7f && c < 0xa0)` elimina C0 y C1, pero deja pasar `U+202A..U+202E` (RLO/LRO), `U+2066..U+2069` (isolates), `U+200E`, `U+200F`, `U+2028` y `U+2029`. Un nombre remoto puede alterar visualmente la línea `Conectado por TLS con "..."` en la terminal.
   - Reproducción: enviar `deviceName` con `\u202e` (no ejecutado).
   - Arreglo más chico: ampliar la condición de `continue` en `clean_name` para descartar esos rangos (o limitar a imprimibles sin controles bidi).

3. **NA-3: `pair()` ignora paquetes válidos distintos de `kdeconnect.pair` de un equipo sin emparejar**
   - Archivo: `spikes/a-tls/src/main.blood:172`.
   - Detalle: `.Some(_) => {}` descarta silenciosamente cualquier paquete válido (p. ej. `kdeconnect.ping` o `Other(...)`) durante el emparejamiento en lugar de cortar la conexión. El bucle igual corta por `limit` (30 s).
   - Reproducción: en `telefono_falso.py`, después de recibir `kdeconnect.pair`, enviar `packet("ping")` antes de `pair=true` (solo leído).
   - Arreglo más chico: cambiar `.Some(_) => {}` por `.Some(_) => fail Stop.BadPacket` en `pair()`.

4. **PA-2 / PA-3 / LI-3: reglas no implementadas todavía en el spike**
   - Archivo: `spikes/a-tls/src/main.blood:157-176` (`pair`) y `spikes/a-tls/src/main.blood:229-250` (`run`).
   - Detalle:
     - **PA-2:** en este spike la PC siempre inicia el emparejamiento y genera `timestamp`, por lo que no valida tolerancia de 30 min en pedidos entrantes (y la confirmación en PC es intencionalmente omitida).
     - **PA-3:** no hay tabla de pedidos pendientes por equipo ni protección contra renovación de plazo/código.
     - **LI-3:** no hay límite de un intento cada 500 ms por dirección/ID. Como atiende una conexión por vez (intencional en el spike), un cliente mudo puede ocupar turnos de 5 s repetidamente hasta que vence `limit` de 60 s en `run()`.
   - Arreglo más chico (al pasar a `core/`): mantener un mapa acotado `std.SecureMap` de último intento por IP/ID (500 ms) y estado de pedido pendiente único por equipo.

### Baja

5. **`MAX_CERT` en Blood (8 KiB) no coincide con `MAX_CERT` en C (100 KiB)**
   - Archivo: `native/tls/tls.blood:36` vs `native/tls/aesy_tls.c:19`.
   - Detalle: falla cerrado con `Failure.Space` si un certificado DER supera 8192 bytes, pero `aesy_tls.c` sí lo admite. No abre ninguna brecha de seguridad.
   - Reproducción: usar un certificado DER de >8192 bytes en `Session.peer_cert()`, `Identity.cert()` o `cert_spki()` (solo leído).
   - Arreglo más chico: alinear la constante `MAX_CERT` (o documentar explícitamente 8 KiB en ambos lados).

6. **LI-1: `read_hello` y `Link.line` leen hasta 4096 bytes por encima de `max` antes de cortar**
   - Archivo: `spikes/a-tls/src/main.blood:30`, `spikes/a-tls/src/main.blood:86-95`, `spikes/a-tls/src/main.blood:147-155`.
   - Detalle: `recv_upto(..., 4096)` y `Session.read` (chunk fijo de 4096) agregan bytes a `rx` antes de que `take_line` verifique `end > max`. El crecimiento está acotado (`MAX_IDENTITY + 4096` = 12 KiB, `MAX_PACKET + 4096` = 68 KiB), pero no es estricto "antes de reservar memoria".
   - Arreglo más chico: pedir `min(4096, max + 1 - rx.len())` bytes por lectura.

7. **LO-1: `run()` no verifica permisos `0700` en `AESY_STATE` y `device_id` se crea con `0644`**
   - Archivo: `spikes/a-tls/src/main.blood:197` y `spikes/a-tls/src/main.blood:218`.
   - Detalle: `device_id()` usa `std.sys.Fs.write_atomic`, que según su documentación crea el archivo con modo `0644` (enmascarado por `umask`), no `0600`. Además, `run()` no valida con `stat` que `AESY_STATE` sea `0700` (solo lo sugiere en el mensaje de error). El certificado ajeno en `save_new` con `0644` dentro de carpeta `0700` es **intencional** en este experimento y no se reporta como fallo.
   - Arreglo más chico: en `core/`, verificar modo `0700` del directorio de estado y crear `device_id` con `0600` (p. ej. `std.os.save_atomic` o `fchmod`).

8. **Mensaje de plazo inconsistente en `pair()`**
   - Archivo: `spikes/a-tls/src/main.blood:165` y `spikes/a-tls/src/main.blood:167`.
   - Detalle: `limit = now() + 30 * SECOND`, pero el mensaje dice `"Hay 25 s."`.
   - Arreglo más chico: unificar el texto con el plazo real (30 s).

9. **`millis()` convierte con `.to_u64()` sin acotar negativos**
   - Archivo: `spikes/a-tls/src/main.blood:13`.
   - Detalle: en Blood las conversiones enteras envuelven sin trap; si el reloj de pared estuviera antes de 1970, `wall().ns` sería negativo y envolvería a un `u64` enorme.
   - Arreglo más chico: `std.num.max(std.sys.Clock.wall().ns / 1_000_000, 0).to_u64()`.

10. **`serve()` lee `pin_path` con `exists` + `read` sin `O_NOFOLLOW` ni cota de tamaño**
    - Archivo: `spikes/a-tls/src/main.blood:114-115`.
    - Detalle: `Fs.exists` usa `lstat` (un symlink roto cuenta como existente y `Fs.read` falla con `ENOENT`, fallando cerrado). Un symlink válido dentro de `AESY_STATE` se seguiría y no hay tope de lectura antes de cargar el archivo. Mitigado mientras `AESY_STATE` sea `0700`.
    - Arreglo más chico: abrir `pin_path` con `ReadNonBlockNoFollow`, verificar archivo regular y leer hasta `MAX_CERT + 1`.

11. **Error espurio en `accept_nonblocking` aborta `run()` con código 2**
    - Archivo: `spikes/a-tls/src/main.blood:235`.
    - Detalle: si `poll` despierta y `accept_nonblocking` devuelve `WouldBlock` (o el par aborta antes del `accept`), el error sale de `run()` y termina el proceso en vez de volver a esperar.
    - Arreglo más chico: ignorar `WouldBlock` / `Interrupted` en `accept_nonblocking` y continuar el bucle.

12. **Etiquetas de reglas cruzadas en pruebas**
    - Archivos: `spikes/a-tls/src/protocol_tests.blood:14,27,35,77` y `spikes/a-tls/telefono_falso.py:87,88,89,123`.
    - Detalle: según `docs/AMENAZAS.md`:
      - La coincidencia de ID en claro, TLS y `CN` (`CVE-2025-66270`) es **ID-1**, no ID-2 (ID-2 es versión de protocolo).
      - La limpieza y recorte del nombre remoto es **PA-4**, no LO-1.
      - El rechazo de `pair=false` está etiquetado como **PA-2**, pero PA-2 es tolerancia de marca de tiempo (30 min) y vencimiento (30 s).
      - La basura en vez de TLS en el canal de control está etiquetada como **AR-4** (que aplica a la conexión de datos de archivos); corresponde a **ID-4**.
    - Arreglo más chico: corregir los nombres de los tests y mensajes de `attack(...)`.

## Resultados de pruebas por mutación (ejecutadas)

Se aplicó una mutación por vez en una copia temporal y se corrió `blood test` o `blood build` + `telefono_falso.py`.

### `spikes/a-tls/src/protocol_tests.blood` (`blood test`)

| Mutación | Resultado | Qué demuestra |
|---|---|---|
| M1: quitar `valid_id(id)` en `parse_identity:47` | **KILLED** | Cubierto |
| M2: cambiar `version != VERSION` a `version < 7` en `parse_identity:47` | **KILLED** | Cubierto |
| M3: quitar `plain.id == inner.id` en `same_device:79` | **KILLED** | Cubierto |
| M4: quitar `plain.version == inner.version` en `same_device:79` | **SURVIVED** | `peer(id)` usa siempre `VERSION = 8`; falta caso con versión distinta |
| M5: quitar `target_version == .Some(VERSION)` en `Peer.is_for:20` | **SURVIVED** | Falta caso con `targetProtocolVersion: 7` o ausente |
| M6: quitar `if count == 32 { break }` en `clean_name:67` | **SURVIVED** | Solo prueba un nombre corto (`"a[31mbc"`); falta probar >32 caracteres |
| M7: quitar `if line.len > MAX_IDENTITY` en `parse_identity:41` | **SURVIVED** | El test de `protocol_tests.blood:59` manda 8000 bytes (< 8192) de `[` |
| M8: quitar `valid_id(plain.id)` en `same_device:78` | **SURVIVED** | Solo prueba IDs válidos (`ID`, `OTHER`) o `b""` |
| M9: quitar `if end > max` en `take_line:105` | **KILLED** | Cubierto |
| M10: desactivar ordenamiento en `verification_input:95` | **KILLED** | Cubierto |

### `native/tls/tls_tests.blood` (`blood test`)

| Mutación | Resultado | Qué demuestra |
|---|---|---|
| T1: ignorar `pinned` en `Session.open:82` | **KILLED** | Cubierto para el lado cliente |
| T2: ignorar `pinned` solo cuando `role == .Server` en `Session.open:81` | **SURVIVED** | Falta caso negativo donde el servidor rechace un cliente con otra clave |

Además (solo leído), `tls_tests.blood` menciona `ID-4` pero no prueba rechazo de TLS 1.1, rechazo sin certificado cliente, ni bloqueo de reanudación/renegociación.

### `spikes/a-tls/telefono_falso.py` (`blood build` + e2e)

| Mutación | Resultado | Qué demuestra |
|---|---|---|
| F1: quitar `if paired && pinned.is_empty()` en `main.blood:117` | **SURVIVED** | No hay prueba con un `.der` vacío preexistente |
| F2: quitar `peer.id == me.id` en `main.blood:110` | **SURVIVED** | No hay prueba donde el remoto se anuncie con el mismo ID que la PC |
| F3: subir `MAX_IDENTITY` de `8192` a `65536` en `protocol.blood:5` | **SURVIVED** | `telefono_falso.py:83` manda 1 MB, no 8193 bytes |
| F4: cambiar `.CreateNew` a `.Truncate` en `main.blood:142` | **KILLED** | Cubierto (`race()`) |
| F5: quitar `if !same_device(...)` en `main.blood:126` | **KILLED** | Cubierto |
| F6: cambiar `.Some(.Pair(false)) => fail Stop.Rejected` a `return` en `main.blood:169` | **KILLED** | Cubierto |
| F7: ignorar `pin_path` al reconectar en `main.blood:115` | **KILLED** | Cubierto |

## Puntos sin hallazgos

- **`native/tls/aesy_tls.c:140` (`notBefore`):** `X509_time_adj_ex(X509_getm_notBefore(x), -365, 0, NULL) &&` sigue la convención de KDE Connect para tolerar relojes atrasados, y el retorno se verifica en la cadena `&&`.
- **`native/tls/tls.blood` (binding y propiedad):**
  - `IdentityPtr` y `SessionPtr` son `priv`, envueltos en `linear struct` (`Identity`, `Session`) consumidos por `move` en `close`/`free`; no hay uso tras liberación desde Blood.
  - Los buffers de entrada (`pinned`, `bytes`, `der`) se copian o usan sincrónicamente en C (OpenSSL incrementa refcounts de `cert`/`key` y `OPENSSL_memdup` copia `pinned`), sin punteros retenidos tras retornar.
  - `failure()` y `sized()` cubren todos los códigos `AESY_E_*` (`-1` a `-8`); las extensiones `i32 -> i64` conservan el signo.
  - `Session.handshake()` distingue correctamente `AESY_OK` (0 -> `true`), `AESY_WANT_INPUT` (1 -> `false`) y errores negativos.
  - `Session.drain()` y `Session.read()` usan buffers de pila `[u8; 4096]` y respetan el tope `cap`.
- **`native/tls/package.blood`:** `caps: []` y `symbols: ["aesy_*"]` mantienen el alcance mínimo.
- **`take_line` (`protocol.blood:103-110`):** el borde `end == max` vs `end > max` es consistente con `parse_identity`.
- **`save_new` (`main.blood:141-145`):** usa `.CreateNew` y falla cerrado ante carrera (`EEXIST`) o escritura parcial (el archivo no vacío con DER inválido bloquea la siguiente conexión con `Failure.Pin`).
- **`serve` (`main.blood:120`):** pasar el remanente de `first` a `link.tls.feed(first)?` está acotado a `<= 4095` bytes (muy por debajo de `INPUT_LIMIT` = 256 KiB).
- **`same_device` (`protocol.blood:77-80`):** compara `valid_id(plain.id)`, `cert_cn`, `plain.id == inner.id` y `plain.version == inner.version`.
- **Intencionales del experimento (no reportados como defectos):** una conexión por vez, solo cliente TLS, sin confirmación en la PC y certificado ajeno guardado con `0644` dentro de una carpeta `0700`.

## Verificación de los arreglos

Commit verificado: `919b909` (integrado con `git merge --ff-only fase-0`, cabeza `d60c758`).

**Veredicto: aprobado para el alcance del spike.** Cada uno de los hallazgos 1, 2, 3, 11 y 12 quedó cerrado sin introducir regresiones de seguridad, y las **9 mutaciones** que antes sobrevivían ahora fallan (`KILLED`). Los hallazgos 4, 6, 7, 9 y 10 quedan intencionalmente para `core/` según `docs/DECISIONES.md`.

### Revisión del diff (`919b909`)

- **`shallow` (`protocol.blood:42-60`):** recorre bytes en O(n) sin reservar memoria, ignora llaves/corchetes dentro de cadenas manejando `\\` y `\"` correctamente, no desborda (`depth` corta en `> 16`) ni baja de 0 (`depth > 0`), y en UTF-8 los bytes multibyte (`>= 0x80`) no colisionan con delimitadores ASCII. Cierra la parte de profundidad de LI-1.
- **`few` (`protocol.blood:62-64`):** acepta la clave ausente, exige que si existe sea array y rechaza si supera `256`, aplicado a `incomingCapabilities` y `outgoingCapabilities`. Cierra la parte de capacidades de LI-1.
- **`clean_name` (`protocol.blood:90-103`):** agrega el filtro de `U+061C`, `U+200E`, `U+200F`, `U+2028..U+202E` y `U+2066..U+2069`, y mantiene el recorte a 32 escalares Unicode (probado con `ñ`). Cierra PA-4 (hallazgo 2).
- **`pair()` (`main.blood:169-174`):** `_ => fail Stop.BadPacket` corta la conexión ante cualquier paquete distinto de `Pair(true)`/`Pair(false)` y `run()` lo captura e informa sin caer. Cierra NA-3 (hallazgo 3).
- **`accept_nonblocking` (`main.blood:236`):** `let .Ok(fd) = (try std.sys.Net.accept_nonblocking(listener)) else { continue }` evita que un despertar espurio aborte `run()`. Nota menor: si ocurriera un error persistente (p. ej. `EMFILE` o `EBADF`), reintentaría hasta agotar `limit` (60 s) en vez de distinguir errores transitorios; queda acotado por el plazo de `run()`.
- **Etiquetas (hallazgo 12):** corregidas en `protocol_tests.blood` (`ID-5`, `ID-2`, `ID-1`, `PA-4`) y en `telefono_falso.py` (`ID-2`, `ID-5`, `ID-1`, `ID-4`, `"el teléfono rechaza"`).

### Mutaciones re-ejecutadas (de a una, en copias temporales)

- **Unitarias (`blood test`):** `M4` (`ID-2: la versión no cambia dentro de TLS`), `M5` (`ID-1: la conexión tiene que nombrar a este equipo`), `M6` (`PA-4: el nombre se recorta a 32 caracteres y no invierte el texto`), `M7` (`LI-1: tamaño, profundidad y cantidad justo en el límite`), `M8` (`ID-1 CVE-2025-66270...`), `T2` (`aesy.tls.ID-3 ID-4...`) -> **6/6 KILLED**.
- **Punta a punta (`blood build` + `telefono_falso.py`):** `F1` (`el ID no coincide`), `F2` (`identidad inválida`), `F3` (`línea demasiado larga`) -> **3/3 KILLED**.
