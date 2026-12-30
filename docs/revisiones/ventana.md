# Revisión adversarial: ventana, arrastre y novedades

Fecha: 2026-12-29

## Hallazgos

### Media — Los nombres repetidos inflan el estado MPRIS retenido

**Archivo:** `daemon/src/remote.blood:94-97`

**Caso:** un teléfono emparejado manda `playerList` con nombres repetidos. `known` se calcula una sola vez antes del bucle y no se actualiza al insertar, así que cada aparición repetida de un nombre todavía desconocido agrega otra estructura `Player`. En envíos posteriores puede conservar los duplicados nombrando cada identidad una sola vez en la lista y usando las posiciones restantes para repetir nombres nuevos. `strings` acepta hasta 64 nombres por paquete, cada uno de hasta 1024 bytes.

**Efecto:** los duplicados no son ilimitados, pero pueden inflar cada remoto hasta cerca de 2080 entradas por equipo (unos 2 MiB de nombres en el peor caso); con 64 dispositivos el estado puede acercarse a 128 MiB, sin contar estructuras y otros datos, bajo `MemoryMax=256M`. `replay` vuelve a serializar ese estado para la ventana. La ventana limita su propia lista a 32, pero eso no limita el estado retenido por el daemon.

**Arreglo propuesto:** deduplicar los nombres del paquete o actualizar `known` en cada inserción, e imponer un máximo por equipo (32 o `MAX_ITEMS`). Prueba sugerida: enviar una lista de 64 copias de un nombre inexistente y comprobar que solo queda una entrada; verificar también el máximo por remoto (LI-1, LI-5).

### Media — Títulos y metadatos MPRIS llegan a la ventana sin límite propio

**Archivo:** `core/src/codec.blood:241-246`

**Caso:** un equipo emparejado manda un `kdeconnect.mpris` cuyo `title`, `artist` o `album` ocupa casi todo el paquete permitido de 1 MiB. El parser conserva esos campos completos; `daemon/src/remote.blood:107-110` los retiene y la ventana los representa directamente en `desktop/src/view.blood:375-382`.

**Efecto:** un solo valor enorme obliga a procesar y dibujar texto de hasta casi 1 MiB. Repetido para reproductores y dispositivos, el contenido permanece en memoria y puede hacer lenta o terminar la ventana. `MAX_PACKET` acota cada paquete, no el total de metadatos retenidos.

**Arreglo propuesto:** validar el tipo y recortar con límite de bytes en `parse_message` (por ejemplo, 512 bytes por campo, en un límite UTF-8 válido), además de fijar un presupuesto total por dispositivo para metadatos. Prueba sugerida: un título mayor al límite debe quedar acotado y el paquete debe seguir siendo procesable (LI-1, LI-5, EN-2).

### Media — La unidad permite escritura en toda la carpeta personal

**Archivo:** `daemon/aesy.service:14`

**Caso:** un fallo explotable en el daemon (por ejemplo, provocado por un paquete de un equipo emparejado) intenta modificar `~/.config`, claves fuera de `.ssh`/`.gnupg`, archivos de shell u otros documentos del usuario. `ReadWritePaths=%h` hace escribible todo el home; las dos rutas inaccesibles no cubren el resto.

**Efecto:** la unidad reduce privilegios del proceso, pero no limita el daño de escritura al estado de Aesy y la carpeta de descargas. Es una superficie mayor que la necesaria para LO-3.

**Arreglo propuesto:** permitir escritura solo en el directorio de estado de Aesy y en el directorio de descargas realmente resuelto por `downloads_dir()`. Si las ubicaciones configurables impiden declararlas estáticamente, resolverlas al instalar la unidad o mover los datos descargados a un directorio dedicado con permiso explícito.

### Baja — `paths_of` no limita el número ni el tamaño de las rutas

**Archivo:** `core/src/uri.blood:13-20`

**Caso:** un emisor de `text/uri-list` devuelve una lista de cientos de miles de URIs cortos, o URIs individuales enormes. `paths_of` recorre la lista completa y agrega cada ruta; el resultado se serializa luego como una orden IPC (`desktop/src/main.blood:169`). El límite de 1 MiB del shim de arrastre no protege la otra entrada de la función: la respuesta D-Bus del portal en `desktop/src/outside.blood:56-57`.

**Efecto:** se hacen muchas asignaciones y se construye una orden potencialmente mucho mayor que el límite de línea del IPC antes de que falle o se cierre la conexión, con riesgo de bloquear o agotar memoria de la ventana.

**Arreglo propuesto:** limitar el tamaño total de la lista, cantidad de rutas y longitud de cada ruta antes de agregarlas; rechazar la lista entera si supera esos topes. Prueba sugerida: lista con más del máximo de rutas y una ruta sobredimensionada deben rechazarse sin producir una orden (LI-1, LI-5).

## Revisado sin hallazgos

- `native/drop/aesy_drop.c`: revisé el orden oferta/enter/leave/drop/selection, el cierre del pipe y el vencimiento. La lectura termina o vence a los 2 s, limita datos a 1 MiB, y el reemplazo de una lectura cancela y destruye su oferta antes de empezar la siguiente. La selección normal se entrega a la UI y no se destruye su proxy desde el shim. Corrí `native/drop/test.sh`: pasaron sus siete casos funcionales y la comprobación de stderr vacío, incluidos reemplazos, selección/portapapeles, liberación durante lectura y límites.
- `daemon/src/store.blood` y `daemon/src/ipc.blood` (`hosts`): el archivo real se llama `hosts`, no `hosts.json`; la lectura usa `read_regular_bounded_nofollow` con 4096 bytes, conserva como máximo 16 IPv4 parseadas y la escritura produce únicamente esas direcciones. No encontré una ruta de forma/tamaño que permita crecimiento no acotado.
- `daemon/src/remote.blood` (`follow_theme`): las dos fuentes se leen con tope de 65536 bytes cada una, solo se difunde cuando cambia una paleta válida y no encontré una espera o reintento vacío.
- `core/src/codec.blood` (`aesy.theme`): exige exactamente `THEME_COLOURS` elementos y rechaza valores que no sean enteros sin signo o excedan `0xffffff`. No encontré una vía de memoria o de acción externa en este mensaje.
- Emparejamiento en ventana: el botón envía el mismo `ask.code` que se muestra, y el daemon/Core vuelve a comparar el código recibido antes de confirmar. No encontré una forma de confirmar un código distinto del que muestra esa solicitud.

## No pude probar

- No ejecuté una sesión real de Hyprland/pkg-ui ni forcé el consumo de memoria hasta `MemoryMax`; los efectos de render y terminación se deducen de los límites y rutas de estado inspeccionados.
- No probé una respuesta maliciosa del portal D-Bus ni construí un caso de regresión automatizado para `paths_of`; la prueba existente solo cubre listas pequeñas y entradas URI inválidas.
