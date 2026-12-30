# Publicación 0.1.0 · `a0c468f..f0cd730`

| Archivo y línea | Qué pasa | Cómo reproducirlo | Gravedad |
|---|---|---|---|
| `paquetes/armar.sh:39,63`, `paquetes/aur/aesy-bin.install:1` | Quitar el paquete puede dejar `aesyd` activo. En Arch queda también la habilitación personal. | Revisar la baja con sesión abierta. DEB y RPM solo hacen [`disable --global`](https://man7.org/linux/man-pages/man1/systemctl.1.html), que no detiene procesos. AUR solo tiene `post_install`. | Alta |
| Ambos README:69 | Permitir solo 1716 entrante bloquea el envío de archivos y puede impedir la conexión con KDE Connect abierto. | Ver `daemon/src/main.blood:22` y `daemon/src/files.blood:188`. Descubrimiento UDP 1716, sesión TCP 1716–1764 y datos TCP 1739–1764. | Alta |
| `instalar.sh:8,20,55` | La actualización pierde el registro de `aesy.service.d/descargas.conf` y deja instalada la configuración anterior. | Instalé con el guion de `a0c468f`, actualicé y ejecuté `--quitar`. El archivo sobrevivió a ambos pasos. | Media |
| `daemon/aesy.service:9`, `daemon/src/files.blood:123–133` | Unidad y receptor eligen carpetas distintas. Puede fallar la recepción. | Configurar `Bajadas` sin `xdg-user-dir` (opcional). La unidad eligió `Downloads`. A la inversa, Blood ignora una línea XDG con comentario final o un `user-dirs.dirs` enlazado. | Media |
| `paquetes/AppRun:9–16` | Cambiar solo la unidad no renueva el entorno del proceso activo. | Reabrir con el mismo binario y otra unidad. Registré `daemon-reload` y `start`, sin reinicio. | Media |
| `paquetes/AppRun:8,18`, ambos README:64 | Con otra instalación detenida, abrir la imagen no inicia el servicio. | Simulé `systemctl --user cat` exitoso sin unidad temporal. Solo abrió la ventana, que ofrece «Iniciar». | Media |
| Ambos README:57–60, `paquetes/armar.sh:79–81` | La AppImage requiere más bibliotecas del sistema. | Ver `compilar.sh:18–21`. Solo incluye wgpu como biblioteca. Entre los requisitos faltan OpenSSL 3, libwayland-client y libxkbcommon. | Media |
| `WebCovers.kt:91–93` | Android interpreta `Location` como redirección incluso en respuestas de error. | En la prueba de RE-3, devolver HTTP 500 con la misma `Location` de una versión válida. Se acepta el número. | Media |
| `AesyService.kt:375–380`, `mobile/src/screens.blood:276–277` | Cada toque lanza un hilo. Una respuesta anterior puede borrar la nueva. | Tocar dos veces. Si la segunda consulta encuentra versión y la primera vence después, desaparece «Ver en GitHub». | Media |
| `AesyModule.kt:29–30`, `AesyService.kt:378`, `mobile/src/state.blood:579,687` | «Preguntando…» queda indefinidamente si se pierde el evento. | Mandar la app al fondo durante la consulta y volver tras 15 s. El receptor se desconectó y la instantánea no conserva la respuesta. | Media |
| Ambos README:73 | «Todo va por TLS» incluye por error el descubrimiento y el saludo inicial. | Seguir `core/src/core.blood:257–280`. La identidad TCP precede a TLS y el anuncio UDP también es público. | Media |
| Ambos README:31, `CHANGELOG.md:8` | Se omiten carpetas vacías y se dan por entregados archivos vacíos sin confirmación. | Enviar una subcarpeta vacía y un archivo de 0 bytes. Ver `daemon/src/files.blood:108–113,207–211`. La estructura y confirmación requieren además otro Aesy. | Media |
| Ambos README:35,53, `CHANGELOG.md:10` | La cámara requiere [Android 12 o posterior](https://github.com/Genymobile/scrcpy/blob/master/doc/camera.md). El giro continuo depende de Hyprland. | Fuera de Hyprland, `desktop/src/mirror.blood:111,181` ofrece girar a mano. El modelo tampoco distingue dos teléfonos iguales (SC-3). | Media |
| `CONTRIBUTING.md:10–21` | Faltan requisitos para compilar desde cero. | Ver `native/wayland/package.blood:13`, `mobile/release.sh:9,30` y `mobile/sdk.gradle:4`. Se necesitan cabeceras de Wayland y xkbcommon, NDK 27.1.12297006, Build Tools 37.0.0 y `rg`. | Media |
| `mobile/release.sh:3,29,36` | Una ruta relativa en `AESY_FIRMA` cambia de base antes de firmar. | Con `AESY_FIRMA=firma.p12`, se buscan ambos archivos dentro de `mobile/.blood-native`. Usar una ruta absoluta. | Baja |
| `AccessActivity.kt:30,36–44` | «Ver en GitHub» puede abrir ajustes. | Sin aplicación que atienda HTTPS, se usa la alternativa prevista para permisos. | Baja |
| Ambos README:37 | Compartir una red Tailscale no basta. | Dos usuarios de la misma red se excluyen por `UserID`. También se requiere IPv4 (`daemon/src/tailnet.blood:23–33`). | Baja |
| `README.md:75`, `README.es.md:74` | Se promete que todo control empieza apagado. | Decodificar `DEFAULT_ALLOWED` en `core/src/device.blood:15–20`. Música y volumen empiezan habilitados. | Baja |
| `README.md:76`, `README.es.md:75` | La lista de lugares escribibles está incompleta (LO-3). | En `daemon/aesy.service:19,24` figuran también el directorio de ejecución `%t` y los temporales privados. | Baja |
| Ambos README:18,44, `paquetes/io.github.alejopek.aesy.metainfo.xml:25` | Faltan las tres capturas referenciadas. | `git ls-tree -r f0cd730 docs/img` no devuelve archivos. | Baja |

## Comprobado

- Pasaron `blood --json check` 0.0.26 en model, daemon, desktop y cli, la sintaxis de los guiones, los dos validadores de escritorio sin red y las 28 pruebas del instalador.
- En temporales, el prearranque creó carpetas con espacios y ñ, renovó enlaces y usó `Downloads` para `$HOME/`. Al mover el árbol de AppImage, `AppRun` conservó ambas rutas correctas (binario 0755, unidad 0644) y pidió reiniciar al cambiar el binario. Usé `systemctl` simulado.
- AUR generó `.SRCINFO` con el SHA-256 exacto del tar de prueba. Hay sumas para wgpu, webgpu.h, Rubik, su licencia y el arranque de AppImage. Coinciden los nombres DEB, RPM y AppImage.
- RE-2/RE-3 por lectura. Solo el botón pide HEAD a una URL fija con plazo de 15 s, sin seguir redirecciones. El modelo compara tres números y el navegador recibe la constante. La firma pasa la ruta del archivo de contraseña, sin leer el secreto en Bash.
- La identidad rechaza directorios enlazados (`native/tls/aesy_tls.c:292–299`). El giro usa el permiso de batería y vence a los 60 s sin renovación (SC-3).

## Sin comprobar

No ejecuté la unidad real ni probé evasiones del aislamiento. Sin ShellCheck, compilaciones, instalaciones reales, teléfono, firma ni consultas reales de Aesy. Quedan por verificar las dependencias en cada distribución, el rendimiento, las capturas publicadas, el APK renombrado, las sumas de publicación, AUR y el canal privado de SECURITY.md.

## Respuesta

| Falla | Qué se hizo |
|---|---|
| Quitar el paquete deja `aesyd` andando | Corregido. DEB: `deb-systemd-invoke --user stop`. RPM: `systemd-update-helper remove-user-units`. AUR: `pre_remove` corta el servicio y deshace el `enable` en cada sesión abierta |
| Puertos del firewall | Corregido: UDP 1716 y TCP 1716 a 1764 |
| `descargas.conf` de la instalación anterior | No se toca: esa unidad nunca se publicó ni está instalada en ningún equipo |
| Unidad y receptor eligen carpetas distintas | Corregido. El servicio lee el enlace que dejó la unidad y ya no hay dos cuentas. `pruebas/archivos.sh` recibe por ese camino |
| AppImage: otra unidad no reinicia | Corregido: también se compara la unidad |
| AppImage con otra instalación detenida | Se deja: si hay una instalada, manda esa, y si la persona la detuvo no se la prende por atrás |
| Bibliotecas de la AppImage | Aclarado OpenSSL 3 en los README. Las de Wayland y xkbcommon las trae cualquier escritorio Wayland |
| `Location` en respuestas de error | Corregido, con su caso en la prueba de RE-3 |
| Un hilo por toque y respuesta vieja que pisa la nueva | Corregido: se pregunta de a una |
| «Preguntando…» para siempre | Corregido: al volver a la app se puede preguntar de nuevo, y la respuesta que llegue tarde vale. Con prueba |
| «Todo va por TLS», carpetas, cámara, Tailscale, permisos, lugares escribibles | Corregidos los textos en los dos README y en `CHANGELOG.md`. Las carpetas vacías quedan anotadas en `PARIDAD.md` |
| Requisitos para compilar | Agregados en `CONTRIBUTING.md` |
| `AESY_FIRMA` relativa | Corregido: se resuelve antes de cambiar de carpeta |
| «Ver en GitHub» puede abrir ajustes | Corregido: sin navegador no abre nada |
| Faltan las capturas | Agregadas en `docs/img/`, con datos inventados |

## Segunda comprobación

Sobre `b8ebb86..17f9494`. Nada grave: ningún arreglo abre un camino para que otro equipo elija dónde se escribe.

| Archivo y línea | Qué sigue mal | Cómo reproducirlo | Gravedad |
|---|---|---|---|
| `README.md:34`, `README.es.md:34` | «Las carpetas conservan su estructura» se lee como válido siempre, y «entre dos Aesy» quedó solo para la confirmación. Con KDE Connect los archivos salen sueltos. Además, un archivo vacío se da por entregado sin confirmación también entre dos Aesy. | Ver `daemon/src/files.blood:207–213`: sin `aesy.files` la carpeta va vacía, y con 0 bytes se publica `done` apenas se manda. | Media |
| `daemon/src/files.blood:124` | **Nueva.** El enlace manda aunque no lo haya dejado este arranque. Con los binarios solos, que el README ahora ofrece, uno viejo gana sobre `user-dirs.dirs`, y si la carpeta ya no existe se vuelve a crear (línea 262). Con la unidad no pasa: lo renueva en cada arranque. | Compilé `downloads_dir` tal cual, con `XDG_DOWNLOAD_DIR="$HOME/Bajadas"` y el enlace a `~/Vieja`, borrada: da `~/Vieja`. Quitar el paquete no borra el enlace. | Baja |
| `daemon/src/files.blood:122` | Con `XDG_CONFIG_HOME` definida pero vacía, la unidad usa `~/.config` y el servicio busca en `/aesy`. Vuelven a ser dos carpetas, y la que elige el servicio no se puede escribir. | La misma prueba con `XDG_CONFIG_HOME=`: la unidad anota `Bajadas` y la función da `Downloads`. | Baja |
| `mobile/src/state.blood:421,693` | Si el pedido falla en el momento (servicio detenido), sale el aviso pero «Preguntando…» queda hasta salir de la app y volver, o tocar de nuevo. | Por lectura: `.Order` con `ok:false` no toca `release`. | Baja |
| `README.md:38`, `README.es.md:38` | Las cámaras piden también scrcpy 2.2, y Ubuntu 24.04, que está en la tabla de descargas, trae la 1.25. | `--video-source` aparece en la documentación de la 2.2. Launchpad da `1.25-1ubuntu1` para noble. | Baja |
| `CONTRIBUTING.md:10` | Faltan cabeceras: fontconfig, FreeType, HarfBuzz y XCB. | Ver `paquetes/ubuntu.sh:15–16` y las dependencias del `PKGBUILD`. No compilé sin ellas. | Baja |
| `mobile/release.sh:3` | **Nueva.** `realpath` sigue los enlaces: si `firma.p12` es uno, el `.clave` se busca al lado del archivo real y no del enlace. Falla con error, no firma mal. | Un enlace `otro/firma.p12` a `real/f-2026.p12`: busca `real/f-2026.clave`. | Baja |

**Cerrado:** las bajas de DEB, RPM y AUR, el reinicio de la AppImage al cambiar la unidad, `Location` en errores, la consulta de a una,
«Preguntando…» al volver, «Ver en GitHub» sin navegador, la firma relativa, los puertos, TLS, Tailscale, los permisos iniciales, los lugares
escribibles, `CHANGELOG.md` y las capturas, que no muestran datos personales. Las tres que se dejaron como estaban tienen un motivo válido.

**Cómo:** `AppRun`, `prerm` y `pre_remove` corrieron con un `systemctl` simulado, también cuando falla en una de dos sesiones. Comparé
contra el código de `systemd-update-helper` 255 y `deb-systemd-invoke` 1.66: las órdenes existen y cortan el servicio en cada sesión.
Un enlace relativo, una carpeta en su lugar o un nombre que no es UTF-8 caen bien en `user-dirs.dirs`. `blood check` pasa en `daemon`.

**Sin comprobar:** instalar y quitar paquetes de verdad, las pruebas de Kotlin y de la app, y la ayuda para los ajustes restringidos en un
teléfono. En HyperOS conviene mirar que el menú ⋮ esté donde dice el texto. «Se enciende al entrar en la sesión» depende de que el
compositor active `graphical-session.target`: Hyprland 0.57 lo hace; no lo miré en Sway ni en niri.

### Respuesta

Corregidas las siete. La unidad le dice al servicio dónde está el enlace (`AESY_DOWNLOADS_LINK`), así con los binarios solos no
interviene y no depende de cómo lea cada uno `XDG_CONFIG_HOME`. Si el servicio no toma la pregunta por la versión nueva, la app
deja de esperar. `AESY_FIRMA` no sigue enlaces. Los textos dicen «entre dos Aesy», scrcpy 2.2 y las cabeceras que faltaban.

El camino para destrabar el acceso a notificaciones se recorrió entero en un Android 16 emulado, instalando el APK desde la app de
archivos. En HyperOS falta.
