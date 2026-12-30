# Decisiones

La más nueva arriba.

## 2026-12-29 · La integridad de un archivo la dan TLS y el tamaño

TLS autentica cada tramo, así que nadie puede alterar los bytes en el camino, y AR-3 detecta si falta o
sobra algo. No se agrega un hash propio: solo cubriría fallas del disco al leer o escribir.

## 2026-12-29 · Qué empieza permitido al emparejar

Encendidos: batería, ping, encontrar, texto y enlaces, notificaciones, multimedia y volumen. Apagados:
entrada remota y archivos, como pidió Ale, y también el portapapeles, porque lleva contraseñas a otro
equipo sin que nadie lo note. La pantalla que sigue al emparejamiento muestra los interruptores.

## 2026-12-29 · D-Bus y volumen en Blood, sin C

`std` ya da sockets Unix, y los dos protocolos son bytes sobre un socket. Van en Blood: `linux/dbus`
(notificaciones, MPRIS) y `linux/pulse` (volumen, contra el servidor compatible de PipeWire). En C quedan
solo TLS y Wayland, porque pasar descriptores por el socket no está en `std`.

## 2026-12-29 · `core/` no usa mapas ni otro formato propio

Los equipos, conexiones y límites son listas de decenas de elementos: recorrerlas es más simple que un mapa
y no hay claves hostiles que hagan colisionar nada. Entre el daemon, la interfaz y Kotlin viaja el mismo
JSON de KDE Connect, ya validado y vuelto a escribir por `core/`.

## 2026-12-29 · La PC espera la respuesta 15 s, no 5

HyperOS tardó unos 4,5 s en descongelar el proceso después del latido, y con un plazo de 5 s la PC cortó una
conexión sana. La PC pasa a esperar lo mismo que el teléfono. Costo: una caída real se nota 10 s más tarde.
**Falta medirlo** usando el teléfono con otras apps, que es cuando se congela.

## 2026-12-29 · Lo que la prueba A no resuelve y `core/` tiene que resolver

La revisión independiente (`spikes/a-tls/REVISION.md`) no encontró fallas críticas ni altas. Se corrigieron
las que `core/` iba a heredar. Quedan para la primera versión, y no se integra red sin ellas:

- PA-2 y PA-3: validar la marca de tiempo de un pedido **entrante** y admitir uno solo por equipo.
- LI-3: un intento cada 500 ms por dirección y por ID, y varias conexiones a la vez.
- LO-1: comprobar que la carpeta de estado sea 0700, y guardar todo con 0600.
- Leer el certificado fijado sin seguir enlaces simbólicos y con tope de tamaño.
- Ser también servidor TLS, que es el caso en que la PC inicia la conexión.
- Confirmar el código en la PC además de en el teléfono.

## 2026-12-29 · El simulador del teléfono se corrige contra el teléfono

KDE Connect 1.37.8 manda `targetProtocolVersion` como texto y el simulador lo mandaba como número: todas
las pruebas pasaban y el Redmi no se conectaba. Cada diferencia que aparezca con la app oficial se copia al
simulador y a una prueba.

## 2026-12-29 · Revisiones de seguridad con Antigravity

El filtro de OpenAI cortó la revisión adversarial de Codex. No se reformula el pedido para esquivarlo. La
regla pide otro proveedor distinto del que escribe, y Antigravity cumple. Alternativa si hace falta Codex:
que Ale pida el acceso para trabajo de seguridad que ofrece el mensaje de error.

## 2026-12-29 · El latido lo inicia la PC

HyperOS congeló el proceso de Android 25 s después de sacarlo de recientes, con servicio en primer plano y
bloqueo de CPU activos, y lo descongeló un paquete **entrante** (`GreezeManager: THAW ... reason : PACKET`).
Un latido que nace en el teléfono no sirve si el teléfono está congelado. Alternativa: que Ale exceptúe a
Aesy del ahorro de batería, como ya tiene a KDE Connect. No se excluyen.

## 2026-12-29 · La paleta se lee de `scheme.json`

Caelestia reescribe `~/.local/state/caelestia/scheme.json` en cada cambio, con todos los roles. Leerlo no
toca la configuración de nadie. La plantilla de usuario que pedía el plan crea un archivo en
`~/.config/caelestia/templates/` y necesita permiso. Queda como alternativa si cambia el formato interno.

## 2026-12-29 · Clang 22 para compilar

Clang 23.1.4 tiene un error conocido de vectorización con `-O2` y `-O3`. `BLOOD_CC` apunta a
`/usr/lib/llvm22/bin/clang` hasta que Arch tenga 23.1.8.

## 2026-12-29 · La prueba A usa el puerto 1717

El protocolo permite del 1716 al 1764. Así convive con el KDE Connect de la PC, sin pausarlo.

## 2026-12-29 · Los worktrees salen de un proyecto aparte en Orca

Aesy figura en Orca como carpeta y no admite worktrees. Se registró `Aesy-worktrees/base`, del mismo
repositorio, como proyecto "base".

## 2026-12-29 · Licencia: GPL-3.0-or-later (aprobada por Ale)

KDE Connect es `GPL-2.0-only OR GPL-3.0-only`. Aesy se escribe mirando su comportamiento, sin copiar
código, pero GPLv3 deja la puerta abierta a hacerlo alguna vez. Es compatible con OpenSSL 3 (Apache-2.0),
Blood (MIT), Blood Native (MIT) y wgpu-native (MIT/Apache-2.0). `scrcpy`, `adb` y `sshfs` se ejecutan
aparte. Se descartó MIT, más permisiva, porque cierra esa puerta.

## 2026-12-29 · El shim de TLS no toca sockets

Trabaja sobre buffers en memoria. La red, los plazos y los límites quedan en Blood, el shim se puede
probar y fuzzear sin red, y es más chico. La clave privada se queda del lado de C: el verificador de
ownership de Blood tiene huecos conocidos.

## 2026-12-29 · El código de verificación sigue al código oficial, no a la guía

La guía del protocolo dice "orden alfabético" para las dos claves públicas. Los clientes de PC y Android
ponen **primero la mayor**. Se sigue a los clientes, porque si no los códigos no coinciden.

## 2026-12-29 · Blood 0.0.26 con Blood Native 0.2.2

Blood Native 0.2.2 fija 0.0.23, pero la API pública de layer-shell (`ui.Window.open_layer`) recién aparece
en 0.0.26. `core/` tiene que compilar igual en los dos lados, así que se fuerza 0.0.26 en la app móvil.
Blood Native pasó su propia versión probada a 0.0.26 el mismo día (#251), cambiando solo la constante.

## 2026-12-29 · Nombre

El proyecto se llama Aesy. Los paquetes propios del protocolo usan el prefijo `aesy.`.

## 2026-12-29 · Idioma

Documentación y mensajes de commit en español. Identificadores del código en inglés.
