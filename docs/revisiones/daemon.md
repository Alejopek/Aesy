# Revisión adversarial del daemon y la CLI

Revisión defensiva de `daemon/src/*.blood`, `cli/src/main.blood`, `native/tls/aesy_tls.c` (desde `aesy_digest_new`), `native/tls/tls.blood` y las partes recientes de `core/` (`safe_folder`, `File.folder`, `File.sum`, `Action.Blocked`), contrastada contra `docs/AMENAZAS.md` y `docs/DECISIONES.md`.

No se modificó código de producción. Se agregaron únicamente `pruebas/hostil.sh` y este informe.

## Resumen por gravedad

| Gravedad | Cantidad | Hallazgos |
|---|---:|---|
| Alta | 1 | H-1: invitados `.Open` inactivos nunca vencen y agotan `MAX_GUESTS_PER_HOST` / `MAX_GUESTS` (LI-2, LI-3) |
| Media | 4 | H-2: `AESY_DOWNLOADS` symlink permite escribir fuera (AR-2); H-3: `aesyFolder` no-string se acepta como raíz (AR-1); H-4: `payloadSize` sin tope superior (AR-3); H-5: dos `aesy send` simultáneos mezclan eventos y código de salida |
| Baja | 5 | H-6: CLI usa `$PWD` en lugar de `getcwd`; H-7: archivo vacío huérfano si `rename` falla en `complete`; H-8: archivo local que crece mientras se envía no se detecta; H-9: TOCTOU sin `O_NOFOLLOW` en `Daemon.offer`; H-10: `wait_ms` ignora `t.until` |

## Qué se hizo con cada uno

| Hallazgo | Resultado |
|---|---|
| H-1 | Corregido de otra forma: sin lugar, sale el desconocido callado más viejo (`Core.make_room`). Con un plazo, los equipos cercanos sin emparejar desaparecerían de la lista. |
| H-2 | No se cambia: que Descargas sea un enlace lo decide la persona y ningún equipo puede provocarlo. Los enlaces de adentro siguen sin atravesarse, con prueba. |
| H-3 | Corregido en `core/src/codec.blood`. |
| H-4 | Corregido: `fallocate` reserva el lugar antes de llamar al otro equipo. |
| H-5 | Corregido: `file` responde qué números de transferencia son y la terminal mira solo esos. |
| H-6 | Corregido: se lee `/proc/self/cwd`. |
| H-7 a H-10 | Corregidos. |

## Hallazgos

### [Alta] H-1 — Invitados `.Open` inactivos no vencen nunca y agotan el cupo de conexiones (LI-2, LI-3)

- **Archivo:** `core/src/core.blood:582`, `core/src/core.blood:601-603` (llamado desde `daemon/src/daemon.blood:197-217`).
- **Cómo se reproduce:** `pruebas/red.sh pruebas/hostil.sh` (caso `LI-2/LI-3`): un equipo no emparejado abre 4 conexiones TLS esperando 550 ms entre cada una, completa el saludo de identidad y queda en silencio.
- **Qué se observó:** Tras 5,5 s (por encima de `HANDSHAKE_MS = 5000`), las 4 conexiones siguen abiertas (`vivas_tras_5.5s=4/4`) y la quinta desde la misma dirección queda bloqueada (`quinta_bloqueada=True`). `Core.tick` solo vence `until` cuando `stage != .Open` y `Core.beats` exige `paired_at is .Some(_)`, de modo que un host puede bloquear indefinidamente su IP (o con 8 IPs ocupar las 32 plazas globales de `MAX_GUESTS`).
- **Cambio propuesto:** Aplicar un plazo de inactividad en `Core.tick` para enlaces `.Open` no emparejados y sin emparejamiento en curso, cerrándolos al vencer.

### [Media] H-2 — `enter_folder` no comprueba `d.downloads` con `lstat`; un symlink en la carpeta de descargas permite escribir fuera (AR-2)

- **Archivo:** `daemon/src/files.blood:68-78`, `daemon/src/files.blood:236-237`.
- **Cómo se reproduce:** `pruebas/red.sh pruebas/hostil.sh` (Test 11): se reemplaza `$tmp/a/bajadas` por un enlace simbólico a `$tmp/afuera_dl` y se envía `via_dl_sym.txt` con `"aesyFolder": "sub"`.
- **Qué se observó:** El daemon siguió el enlace de `d.downloads`, creó `sub/` afuera y completó la escritura en `$tmp/afuera_dl/sub/via_dl_sym.txt` (`state: "done"`).
- **Cambio propuesto:** Validar con `lstat` que `d.downloads` no sea un enlace simbólico (o resolver con `openat2` y `RESOLVE_NO_SYMLINKS`) antes de crear carpetas o temporales.

### [Media] H-3 — `aesyFolder` con tipo distinto de cadena se acepta silenciosamente como carpeta raíz (AR-1)

- **Archivo:** `core/src/codec.blood:171`.
- **Cómo se reproduce:** `pruebas/red.sh pruebas/hostil.sh` (Test 3): un equipo emparejado envía `kdeconnect.share.request` con `"filename": "nonstr.txt"` y `"aesyFolder": 123`.
- **Qué se observó:** `text(b, "aesyFolder") ?? ""` descarta silenciosamente el tipo inválido y trata la carpeta como `""`, guardando `nonstr.txt` en la raíz de descargas (`state: "done"`).
- **Cambio propuesto:** Rechazar el paquete cuando la clave `aesyFolder` exista y su valor no sea una cadena.

### [Media] H-4 — `payloadSize` no tiene tope superior ni se verifica contra el espacio disponible (AR-3)

- **Archivo:** `core/src/codec.blood:42-47`, `daemon/src/files.blood:231-260`.
- **Cómo se reproduce:** `pruebas/red.sh pruebas/hostil.sh` (Test 2): un equipo emparejado envía `gigante.bin` con `"payloadSize": 1099511627776` (1 TiB).
- **Qué se observó:** El daemon creó el archivo temporal `.part`, abrió la conexión TLS al puerto anunciado y emitió `total: 1099511627776` sin rechazo previo (solo falló con `closed` cuando el par cerró la conexión).
- **Cambio propuesto:** Establecer un tope máximo o verificar el espacio libre en disco antes de abrir la conexión de datos.

### [Media] H-5 — Dos `aesy send` simultáneos al mismo equipo mezclan eventos de progreso y códigos de salida

- **Archivo:** `cli/src/main.blood:191-204`, `daemon/src/ipc.blood:159`.
- **Cómo se reproduce:** `pruebas/red.sh pruebas/hostil.sh` (Caso 5): se lanzan dos `aesy send Dos ...` en paralelo (`big1.bin` de 20 MiB y `small2.bin`).
- **Qué se observó:** Ambos clientes consumen todos los eventos `transfer` del mismo equipo sin distinguir número de transferencia (carrera dependiente de la temporización: en una corrida se vio `s1_vio_small2=1 s2_vio_big1=1`, en otra terminó sin cruzarse), mezclando líneas de progreso y saliendo con el primero que ve `left == 0`.
- **Cambio propuesto:** Devolver en la respuesta IPC de `"do":"file"` los números `no` creados y filtrar por ellos en la CLI.

### [Baja] H-6 — La CLI resuelve rutas relativas usando `$PWD` en lugar del directorio actual real

- **Archivo:** `cli/src/main.blood:180-185`.
- **Cómo se reproduce:** `pruebas/red.sh pruebas/hostil.sh` (Caso 4): `(cd "$tmp/cwd_real" && PWD="$tmp/cwd_fake" aesy send Dos rel.txt)`.
- **Qué se observó:** Buscó `rel.txt` bajo `$tmp/cwd_fake` y falló con `No se pudo leer o escribir el archivo.`.
- **Cambio propuesto:** Resolver rutas relativas con `getcwd` del sistema en vez de leer la variable de entorno `PWD`.

### [Baja] H-7 — Si `rename` falla en `Daemon.complete`, queda un archivo vacío huérfano creado por `reserve`

- **Archivo:** `daemon/src/files.blood:408-412`.
- **Cómo se reproduce:** Inspección de código (fallar `rename(temp, path)` después de `reserve(d.transfers[i].dir, d.transfers[i].name)`).
- **Qué se observó:** `give_up` elimina `temp` pero no el archivo vacío `path` recién creado por `reserve`.
- **Cambio propuesto:** Eliminar `path` si `rename` falla antes de llamar a `give_up`.

### [Baja] H-8 — Si un archivo local crece mientras se envía, se completa silenciosamente como válido

- **Archivo:** `daemon/src/files.blood:296-306`.
- **Cómo se reproduce:** Inspección de código (`supply` solo detecta truncamiento cuando `read_at` devuelve `0`).
- **Qué se observó:** Solo se leen los primeros `size` bytes iniciales y el envío termina en `done` con un `aesySum` coherente con ese prefijo.
- **Cambio propuesto:** Verificar con `stat_fd` al terminar la lectura si el tamaño o la fecha de modificación cambiaron y devolver `Trouble.Changed`.

### [Baja] H-9 — TOCTOU sin `O_NOFOLLOW` en `Daemon.offer`

- **Archivo:** `daemon/src/files.blood:183` (frente a `gather` en `daemon/src/files.blood:100`).
- **Cómo se reproduce:** Inspección de código (reemplazar un archivo regular de `depth > 0` por un enlace simbólico entre `gather` y `offer`).
- **Qué se observó:** Aunque `gather` excluye enlaces simbólicos dentro de carpetas (`depth > 0`), `offer` abre con `.ReadNonBlock` sin `O_NOFOLLOW` y seguiría el enlace.
- **Cambio propuesto:** Recordar en `Job` si la entrada proviene de `depth > 0` y abrirla con `O_NOFOLLOW` en `offer`.

### [Baja] H-10 — `Daemon.wait_ms` ignora el plazo `until` de las transferencias activas

- **Archivo:** `daemon/src/daemon.blood:226-230`.
- **Cómo se reproduce:** Inspección de código (`wait_ms` solo toma `addresses_at`, `announce_at` y `core.next_tick`).
- **Qué se observó:** Los vencimientos de `OFFER_MS`, `CLOSING_MS` y `STALL_MS` pueden retrasarse hasta `ADDRESSES_MS` (2 s).
- **Cambio propuesto:** Incluir el mínimo `t.until` de las transferencias activas en `Daemon.wait_ms`.

## Revisado y sin problemas

- **LO-1:** Con `umask 0000`, la carpeta de estado queda en `0700` y `device_id`, `identity.pem` y `devices.json` quedan en `0600`.
- **LO-2:** El socket IPC nace `0600`, valida `SO_PEERCRED` contra `uid` y respeta `MAX_CLIENTS = 16` cerrando los extras (`2/2`).
- **LI-1 / LI-5:** Identidad mayor a 8 KiB y JSON con profundidad mayor a 16 se descartan sin tumbar el daemon ni filtrar descriptores (`10 -> 10`).
- **epoll y recursos:** Sin giro de `epoll` en reposo (`delta=0 ticks/0.5s`); los cortes en cada etapa y los saludos TCP de a 1 byte no filtran FDs ni cuelgan el daemon.
- **PE-2 / `Action.Blocked`:** Al apagar `ping` y enviar dos paquetes seguidos se emite un único evento `blocked` por función y conexión.
- **AR-1 / `safe_folder`:** `../escape` y `a\b` se rechazan sin abrir conexión de datos.
- **AR-3 / `aesySum`:** Checksum inválido, byte extra tras el SHA-256 y transferencia truncada fallan limpio sin dejar el archivo final; transferencia recibida de a 1 byte con `aesySum` válido llega íntegra.
- **26 puertos ocupados (1739..1764):** `aesy send` falla limpio con `busy` (`Hay demasiadas transferencias en curso.`) y ambos daemons siguen conectados.
- **RE-1:** Los registros de ambos daemons no contienen nombres de archivo ni contenido.
- **`native/tls/aesy_tls.c` desde `aesy_digest_new` y `native/tls/tls.blood`:** Manejo correcto de `EVP_MD_CTX` (reserva, liberación en fallo, `Digest` lineal, validación de tamaño de salida y reinicio en `aesy_digest_finish`).

## Qué no se pudo probar

- **Disco lleno (`ENOSPC`):** requiere montar un `tmpfs` acotado o cuotas, fuera de alcance sin root.
- **Carpeta de descargas no escribible (`chmod 0555`):** `pruebas/red.sh` usa `unshare --user --map-current-user --keep-caps`, lo que mantiene `CAP_DAC_OVERRIDE` dentro del namespace y permite escribir en directorios `0555`.
- **LO-2 con otro UID real y LO-3 (unidad de systemd):** no hay otro usuario del sistema ni unidad de systemd en el repositorio todavía.

## Salida de `pruebas/red.sh pruebas/hostil.sh`

El guion termina en ~20 s (ver `pruebas/hostil.sh`): informa `OK` en los controles sanos, `OMITE` en `0555` por `CAP_DAC_OVERRIDE` y `FALLA` en los hallazgos reproducidos dinámicamente (H-1 a H-4 y H-6 en la corrida final; H-5 es intermitente por carrera de temporización).

## Segunda revisión

Se revisaron los arreglos H-1 a H-10, `daemon/src/notes.blood`, `desk.blood` y `remote.blood` contra
`docs/AMENAZAS.md`. Se compilaron daemon y CLI, y se corrió `pruebas/red.sh pruebas/hostil.sh` en las redes
aisladas. Ambos builds terminaron bien y todos los casos del guion dieron `OK`, salvo el caso de permisos
0555 omitido por `CAP_DAC_OVERRIDE`. No se usó la red, el estado ni el escritorio reales.

### Hallazgos

#### [Alta] H-11 — Las notificaciones permiten retener varios GiB y llenar la pantalla (LI-1, LI-3)

- **Archivo:** `core/src/codec.blood:191-202`, `daemon/src/remote.blood:81-88`, `daemon/src/notes.blood:68-75`.
- **Cómo se reproduce:** Solo lectura: un equipo emparejado con `Notifications` permitido manda hasta 100
  `kdeconnect.notification` con IDs distintos y texto cercano a 1 MiB. Repetir desde equipos emparejados;
  el límite de paquetes es por mensaje, pero no hay límite de bytes ni de frecuencia para el historial.
- **Qué se observó:** `parse_message` deja `Notice.text` sin límite de campo; `remember` guarda hasta 100
  avisos por equipo. Con 64 equipos, el límite teórico supera 6 GiB (100 × 1 MiB × 64), además de que
  `notify_packet` presenta avisos. Los textos se truncan al mandar la notificación al escritorio, pero
  `Remote.notices` conserva el contenido completo. Textos y enlaces directos también pueden ocupar hasta
  1 MiB por mensaje en `Shown.topic`, hasta `MAX_SHOWN = 200`, y generar 200 avisos visibles.
- **Cambio propuesto:** Limitar bytes totales por equipo y globales en el estado recordado, descartar
  mensajes que excedan un tope pequeño de campo y aplicar una cuota temporal a notificaciones nuevas.

#### [Baja] H-12 — El nombre de emparejamiento puede falsear visualmente las comillas (PA-4)

- **Archivo:** `daemon/src/notes.blood:128-130`.
- **Cómo se reproduce:** Solo lectura: un equipo no emparejado anuncia un `deviceName` como
  `"Equipo de Ale"` y solicita emparejarse.
- **Qué se observó:** El nombre se limpia y se recorta, pero las comillas internas se muestran sin escapar
  dentro del título que ya lo delimita con comillas. La pantalla de comparación conserva el código y no
  actúa sola, aunque el nombre puede hacer ambiguo quién pide la acción.
- **Cambio propuesto:** Escapar comillas en el nombre o mostrarlo en un campo separado del texto de
  confirmación.

### Arreglos anteriores

- **H-1:** `make_room` reemplaza un invitado abierto, o rechaza si todos los candidatos están emparejando;
  las conexiones de saludo siguen venciendo por `HANDSHAKE_MS`. El caso de 4 invitados pasó (`quinta_bloqueada=False`).
- **H-2:** Se mantiene como decisión local: la ruta base de descargas puede ser un symlink elegido por la
  persona; los symlinks dentro de ella no se atraviesan (los casos existentes pasaron).
- **H-3/H-4:** El campo `aesyFolder` no-string se rechaza y `fits` limita tamaño y reserva bloques; el caso
  de 1 TiB se rechazó antes de conectar.
- **H-5/H-6:** La CLI filtra los números de transferencia de su respuesta y resuelve rutas desde
  `/proc/self/cwd`; ambos casos concurrentes y de `PWD` desactualizado pasaron.
- **H-7/H-8/H-9/H-10:** La limpieza tras fallar `rename`, la comprobación de `mtime` al terminar de leer,
  `ReadNonBlockNoFollow` para archivos anidados y el mínimo de `Transfer.until` están presentes. Se leyeron
  las rutas; no se forzaron carreras de disco/tiempo.

### Notas de permisos y tolerancia a fallos

- En `notes.blood`, abrir enlaces y mostrar archivos requiere una acción de notificación; el enlace pasa
  por `is_web` y solo acepta `http(s)`. Copiar texto también requiere acción. Un desconocido solo recibe
  la interfaz de emparejamiento; no se encontró una ruta que abra, copie o habilite funciones sola.
- La confirmación entrante pide comparar el código y requiere acción local; `Core.confirm` comprueba el
  código actual. El nombre del dispositivo sí es texto controlado por el otro lado (H-12).
- `core` revisa permisos al recibir y enviar. Entrada, volumen, reproductores y clipboard ejecutan acciones
  solo después de `Deliver`; errores de Wayland, D-Bus y Pulse se descartan/reconectan por separado en
  `desk.blood`. Esta tolerancia se verificó por lectura, no apagando servicios reales.
- Las notificaciones de escritorio truncan título/cuerpo, limpian controles y escapan marcado cuando el
  servicio anuncia `body-markup`; los tests de `linux/notify` cubren esto. El límite de renderizado no
  limita el estado retenido por el daemon, que es H-11.

## Lo que no se había podido probar (30/12)

Sin root alcanza con un espacio de usuarios propio.

- **Disco lleno:** `pruebas/archivos.sh` monta un disco de 3 MiB. No quedaban restos, pero quien mandaba esperaba
  10 s y leía "no respondió a tiempo": quien recibe reservaba el lugar antes de conectarse y nunca llamaba. Ahora se
  conecta y corta, y quien manda lo sabe al instante. En Android un disco lleno figuraba como "el otro equipo cortó".
- **Permiso apagado del otro lado:** decía lo mismo que un equipo que no responde. Ahora dice que no lo aceptó y qué
  revisar. Sigue tardando 10 s: el protocolo no tiene forma de decir que no.
- **LO-2 con otro UID real:** `pruebas/otro-usuario.sh`. Otro usuario no llega al socket, y si alguien le afloja los
  permisos a mano, conecta pero el daemon no le contesta.
