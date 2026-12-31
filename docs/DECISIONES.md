# Decisiones

La más nueva arriba.

## 2026-12-30 · Las tarjetas van en filas y se mueven dentro de una sola pila

Se guardan en `ventana.json` por filas: `media+transfers|notices` son dos columnas, la primera con dos tarjetas. La primera
versión le daba a cada una un lado, y Ale no podía poner dos juntas si las demás estaban a todo el ancho. Al arrastrar se prueban
todos los lugares posibles y gana el que la deja más cerca de la mano. Entran las columnas que den al menos 352 puntos, y el
tablero usa toda la ventana. Con una sola columna, ordenar no desarma las filas. Se dibujan como hermanas y se ubican con su margen, con los altos medidos del cuadro anterior:
`pkg/ui` suelta el arrastre y pierde el foco si un nodo cambia de padre, así que no puede haber una caja por
columna. Tocar el nombre muestra botones para moverla sin arrastrar (WCAG 2.5.7).

## 2026-12-29 · Lo que está abierto en pantalla es de un equipo

Texto a medio escribir, permisos por aceptar, touchpad y barras quedan atados al equipo que se veía. Si ese
equipo se va, se cierran. Antes, el siguiente de la lista heredaba lo que estaba escrito para otro.

## 2026-12-29 · El teléfono usa copias de `core/`, `model/` y `theme/`

Blood Native genera su propio `workspace.blood` y no admite paquetes locales, y Blood no acepta miembros de
afuera ni enlaces simbólicos. `mobile/compartir.sh` copia las tres carpetas a `mobile/src/compartido/`, que
git ignora. Alternativa descartada: duplicar el código a mano.

## 2026-12-29 · Las dos interfaces comparten el estado (`model/`)

Equipos, transferencias, avisos, música, textos en dos idiomas y la forma de los íconos se escriben una vez.
Solo cambia cómo se dibujan: `pkg/ui` en la PC y Blood Native en el teléfono.

## 2026-12-30 · El código lo confirman los dos

`core/` pide que cada lado diga "es el mismo", también el que empezó: quien pide es justo quien puede estar
hablando con un impostor. KDE Connect se lo pregunta solo al que recibe. La regla (`Ask.open`) está en `model/`
porque las dos interfaces la habían escrito por su cuenta, y mal: nadie podía terminar de emparejar tocando.

## 2026-12-30 · Un Android de prueba en una red aparte

Antes del Redmi, la app se prueba en un Android 16 emulado, en una red sin salida y contra un escritorio falso.
Sirve para el comportamiento, no para medir: la pantalla la dibuja el procesador y no hay Wi-Fi de verdad.

## 2026-12-29 · El teléfono recibe los colores de la PC (`aesy.theme`)

La PC manda 16 colores al unirse y cada vez que cambian. Es un permiso más, encendido de entrada: solo pinta.
El daemon relee `scheme.json` cada 2 s: en el teléfono esa demora no se nota y evita otra llamada al sistema.
La ventana, que sí se ve al lado de Caelestia, usa `inotify`.

## 2026-12-29 · El permiso se mira también al enviar

Apagar "portapapeles" para un equipo corta los dos sentidos. Si solo se mirara al recibir, la PC seguiría
mandando lo copiado a un teléfono al que se le quitó el permiso.

## 2026-12-29 · Sin lugar, sale el desconocido callado más viejo

La revisión propuso un plazo para los equipos sin emparejar. Con un plazo, los equipos cercanos desaparecen de
la lista y no se pueden elegir. Se desaloja al más viejo cuando hace falta el lugar (LI-3).

## 2026-12-29 · Descargas puede ser un enlace

Que la carpeta de Descargas sea un enlace simbólico lo decide la persona, y ningún equipo puede provocarlo. Los
enlaces de adentro no se atraviesan nunca (AR-1).

## 2026-12-29 · Los archivos se eligen con el portal del escritorio

La ventana no lista carpetas: pide el diálogo a `xdg-desktop-portal`. Si falta, lo dice, y queda arrastrar.

## 2026-12-29 · La unidad de systemd escribe en dos carpetas

`ProtectSystem=strict` no cubre `/home`: hace falta `ProtectHome=read-only` y abrir solo el estado de Aesy y
Descargas. `RestrictSUIDSGID` queda puesto. `instalar.sh` detecta la carpeta de Descargas y `--quitar` deshace
todo.

## 2026-12-29 · Gestos del touchpad

Un toque es clic; dos dedos, clic derecho; tres, el del medio. Dos dedos desplazan, en sentido natural. Tocar
dos veces y arrastrar mueve cosas. Un toque dura hasta 250 ms y el segundo llega antes de 200 ms. El botón se
suelta siempre: al levantar el dedo, al salir de la pantalla y, en la PC, si el teléfono se corta.

## 2026-12-29 · Lo que se copia en el teléfono sale solo con Aesy abierta

Android 10 no deja leer el portapapeles en segundo plano y no se evade. Con Aesy cerrada están el mosaico de
ajustes rápidos y el botón de la notificación. Lo marcado como sensible no sale por ningún camino.

## 2026-12-29 · El tema elegido se guarda aparte

`~/.config/aesy/tema.json`. No se toca la configuración de Caelestia ni la de Hyprland.

## 2026-12-29 · La línea late solo si alguien la mira

Con la ventana sin foco, tapada, minimizada o la app escondida no se dibuja ningún cuadro. "Ahorro" quita el
latido y "Quieto" además las ondas. El movimiento reducido de Android cuenta como "Quieto".

## 2026-12-29 · Cambió el reparto por las cuotas

Todas las cuentas de Antigravity quedaron sin cuota hasta el 6 de enero. Lo que faltaba de Kotlin, C y revisión
lo hizo Codex con GPT-6 Luna, y lo de Codex lo revisó Claude. Se mantiene la regla: revisa otro proveedor.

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

2026-12-30: pasó también con una revisión de corrección, sin nada ofensivo en el pedido. Tampoco se reformuló. Con
Antigravity sin cuota hasta el 6 de enero, lo escrito desde `405cdf5` queda **sin revisar por otro proveedor**.

2026-12-30, más tarde: Ale pidió probar con otro pedido, y si no, con Claude. Se le dio a Astra uno más corto, que pide buscar
fallas de funcionamiento en un rango de commits y dice lo mismo que antes sobre qué es Aesy. Lo terminó: 17 fallas, en
`docs/revisiones/app.md`. No se le escondió nada: si el filtro vuelve a cortar, sigue Claude.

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

## 2026-12-30 · Lo que se escribe en el teléfono va arriba del teclado

Texto, IP y color se escriben en una barra fija, pegada arriba del teclado. Adentro de la página, el teclado
tapaba el campo y Blood Native no desplaza solo. Sin conexión no se manda y el borrador queda.

## 2026-12-30 · Un número de respuesta es de una conversación

Hay apps que usan el mismo aviso para personas distintas. El teléfono cambia el número de respuesta cuando cambia
la conversación: el acceso directo del aviso y, si no tiene, el título junto con la orden que manda la respuesta,
porque dos personas pueden llamarse igual. La ventana se queda con el
número que había al empezar a escribir. Si cambió, avisa y borra el borrador: es preferible perderlo a mandarlo a
otra persona.

## 2026-12-30 · El instalador anota lo que pone

`instalar.sh` guarda la suma SHA-256 de cada archivo que pone en `~/.local/share/aesy/instalado`, solo de la versión
actual. Si encuentra uno que no puso, o que cambió, no instala y dice cuál; `--quitar` borra solo los que siguen
iguales. Arma todo en una carpeta aparte antes de copiar, y no usa una lista que no haya escrito él. No instala en
rutas con comillas, `$` o barras invertidas: el lanzador y systemd las entienden distinto.

## 2026-12-30 · Cada dato con su dueño

Tres revisiones seguidas encontraron variantes de las mismas fallas, así que se replantearon en vez de emparcharlas:

- **El pedido de emparejar** vivía en una conexión y se copiaba a la siguiente. Ahora es de un certificado y está en
  su propia lista: las conexiones se abren y se cierran en cualquier orden sin tocarlo.
- **Lo que se escribe** iba al equipo que se estuviera mirando al enviar. Ahora lleva adentro para quién es.
- **«Está conectado»** no alcanza para saber si el otro lado empezó de cero: un teléfono que pierde el Wi-Fi y vuelve
  antes de que la PC lo note nunca figuró desconectado. `core` da el número de la conexión, y quien guarda algo del
  otro lado lo compara.

## 2026-12-30 · Lo que enseñó el primer teléfono real

Con el emulador todo andaba. En el Redmi los dos Aesy no se encontraban, por tres supuestos que ninguna red de prueba
ponía en duda:

- **Un programa por equipo.** KDE Connect estaba abierto en los dos lados y tenía el UDP 1716. Ahora se comparte, y un
  anuncio a toda la red les llega a los dos. Lo que se manda a una IP en particular le llega solo a Aesy: con los dos
  abiertos, «agregar por IP» de KDE Connect no encuentra a la PC. El límite de intentos por dirección pasó de uno a
  cuatro cada medio segundo, porque los dos programas del teléfono contestan juntos. No se ofrece el KDE Connect del
  propio equipo, ni el de uno que ya tiene Aesy.
- **Un teléfono sin VPN.** Con Tailscale, Android prohíbe elegir el Wi-Fi: la app no podía llamar ni anunciarse. Ahora
  lo intenta y, si no puede, decide el sistema.
- **Un anuncio siempre llega.** Por Wi-Fi se pierden. La PC repite cada segundo durante el primer medio minuto, y el
  teléfono hasta tres veces. Si ya hay un equipo unido la PC no le grita a toda la red, porque ese volvería a llamar.

## 2026-12-30 · Los avisos, por app

Con un teléfono de verdad la lista de la ventana medía varias pantallas. Ahora hay un renglón por app con lo último que
avisó, se abre de a una, y pasando cinco apps las demás quedan detrás de un botón. Se agrupa por el nombre de la app
porque es lo único que el protocolo garantiza. «Descartar» una app o todas manda un pedido por aviso, igual que hacerlo
a mano: KDE Connect no tiene uno para varios. No pide confirmar, como el botón del propio Android.

## 2026-12-30 · La interfaz es una escena, no un panel

La primera versión se parecía demasiado a KDE Connect. Ahora la PC y el teléfono son dos cuerpos unidos por un hilo, lo
que se puede hacer cuelga de él y lo que cruza se ve cruzar, en los dos lados. Todo se mueve con resortes, así que se
puede interrumpir. El costo tiene tope: 30 cuadros por segundo si nadie toca nada, 60 si algo responde a la mano, cero sin
foco. «Ahorro» deja solo lo que responde y «Quieto» no mueve nada.

## 2026-12-30 · scrcpy lo abre la ventana

El daemon no puede ejecutar programas, y así se queda. La ventana pregunta a `adb` qué hay enchufado y lanza `scrcpy` en
una sesión propia: cerrar Aesy no cierra la pantalla del teléfono. Si hay más de un teléfono, elige la persona: no hay
forma segura de saber cuál es el emparejado. Se descartó mostrarla adentro de Aesy: obliga a decodificar video, y
scrcpy ya lo hace bien. Usar la cámara como webcam pide el módulo `v4l2loopback`, que no se instala sin permiso.

## 2026-12-30 · Tailscale: preguntar, no configurar

El daemon lee qué equipos hay y se anuncia solo a los de la misma persona que están en línea. No hay nada que tocar: si
los dos tienen Tailscale, se encuentran. En «Agregar» se ve cuáles son.

## 2026-12-30 · Los emojis se dibujan aparte

`pkg/ui` no usa fuentes a color en Linux. La ventana lee Noto Color Emoji, saca el PNG de cada emoji y lo pone entre las
palabras, cortando los renglones a mano. Solo en avisos y en lo que suena; si la fuente no está, quedan como antes. En el
campo para responder todavía salen como cuadraditos.

## 2026-12-30 · La barra se esconde contra el borde

Con Ctrl+B o tocando la marca. Se recuerda. Queda una gota asomando para traerla con el mouse, y los atajos Ctrl+1 a
Ctrl+9 siguen andando con la barra escondida.

## 2026-12-30 · La app del teléfono manda triángulos

En el Redmi, el inicio gastaba un núcleo entero y la memoria subía sola hasta 546 MB. El motivo no era Blood:
`react-native-svg` arma con el procesador una imagen nueva del tamaño de la vista en cada cuadro. Se reemplazó por una vista
propia, `AesyInk` (Kotlin). Blood sigue calculando todas las formas y la vista solo las pinta.

- **Triángulos y no trazos.** Una forma que cambia en cada cuadro obliga a Android a pintarla con el procesador y subirla.
  Las nuestras tienen los puntos enfrentados de a pares o se ven enteras desde el centro, así que los triángulos salen
  directo. El borde se desvanece en un píxel porque la placa no suaviza triángulos.
- **Viaja poco.** De cada punto va cuánto se mueve, en décimas; un contorno repetido es un `=`; la curva entre puntos la
  completa la vista; los íconos se calculan una vez.
- **Veinte cuadros por segundo si nadie toca nada, sesenta cuando algo se mueve.** Lo que queda es el costo fijo de
  presentar un cuadro: con más, la batería lo paga y la escena, que respira despacio, no gana.

Alternativas: dibujar la escena entera en Kotlin (gasta algo menos, pero lo visible dejaría de estar en Blood) o Skia
(suma 8 MB). `react-native-svg` se sacó del proyecto.

El servicio, además, guardaba cada aviso entero con sus fotos. Ahora guarda solo las acciones, que es lo que hace falta para
responder.

## 2026-12-30 · La carátula de internet la baja el teléfono

Muchos reproductores no dan un archivo sino una dirección `https`. Ale eligió que la baje el teléfono: es quien la muestra,
y el daemon sigue sin salir a internet (IM-2). Se descartó que la baje la PC (el daemon empezaría a hacer pedidos por
direcciones que elige otro programa) y no mostrarla. Viene encendido, con interruptor en Ajustes, y es lo único de Aesy
que sale a internet. Usa OkHttp, que ya viene con React Native.

## 2026-12-30 · La cámara se endereza sola

scrcpy muestra lo que da el sensor, que está acostado dentro del teléfono. El teléfono le cuenta a la ventana cómo está
parado (`aesy.turn`) y ella abre scrcpy ya derecho; si después se gira, le manda a scrcpy su propio atajo de rotar. Lo hace
por el socket de Hyprland, que lo entrega a esa ventana sin mover el foco ni tocar lo que se está escribiendo. En otros
escritorios se abre derecha pero no sigue el giro, y la ventana dice con qué teclas se hace. El teléfono manda también su
modelo: por el cable puede haber otro, y la imagen de uno no se gira con lo que cuenta el otro. Se descartó decodificar el
video adentro de Aesy, por lo mismo que antes.

Desde la 4.0 scrcpy traba la proporción de su ventana y en un escritorio de mosaicos queda contra un borde. Se le pide que
no. Si no conoce la opción, se abre de nuevo sin ella.

## 2026-12-30 · wgpu-native se compila con una línea cambiada

La biblioteca publicada reserva de entrada unos 220 MB de memoria de video, que en una placa integrada salen de la RAM, y
`wgpu.h` no deja pedir otra cosa. `native/wgpu/instalar.sh` baja esa misma versión, comprueba su huella, cambia
`memory_hints` y la compila (un minuto). Con la ventana de 1808x1018 pasa de 243 a 66 MB, y de 221 a 45 en 400x500; CPU y
GPU quedan igual. Alternativas: usar OpenGL, que no es seguro que dé una ventana transparente, o dejarlo. La
biblioteca publicada también sirve: solo gasta más.

Desde la 0.3.0 se compila además sin OpenGL. Blood pide Vulkan para dibujar, pero al empezar arranca todos los métodos, y
OpenGL carga los controladores de cada marca instalada aunque no haya una placa de esa marca. En una notebook con Intel y el
paquete de NVIDIA, la ventana pasa de 60 a 35 MB (PSS). Las mismas nueve pantallas difieren entre bibliotecas lo mismo que
cada una consigo misma, que es lo que se mueve; con vidrio y todo en movimiento, el procesador queda igual. No se pierde nada: sin
Vulkan la ventana tampoco abría antes. Bajar más tocando el asignador de memoria se probó y no cambia.

## 2026-12-30 · El lector de avisos se reconecta solo

Al actualizar la app, HyperOS dejó el lector de avisos sin conectar aunque el permiso seguía dado: sin avisos ni música
en la PC, y sin ninguna señal. `requestRebind` no sirve ahí. A los diez segundos de arrancar, si hay permiso y no hay lector,
el servicio apaga y prende ese componente y Android lo conecta. Reproducido y comprobado en el Redmi.

## 2026-12-30 · «Buscar actualización» pregunta y nada más

Se le pide a GitHub a dónde manda `releases/latest` y de esa dirección sale la versión: un pedido de encabezados, sin API ni
JSON. En la PC lo hace `curl` y en el teléfono el cliente que ya baja las carátulas. Solo al tocar el botón. Se descartó
preguntar al abrir, porque le contaría a GitHub cada vez que se usa, y bajarla sola, porque Aesy tendría que comprobar
firmas y pedir permisos para reemplazarse: de eso ya se ocupan los paquetes. Una versión marcada como preliminar en GitHub
no aparece acá.

## 2026-12-30 · Una portada que no baja se reintenta cada media hora

Eran diez minutos. Con el mismo tema durante horas, eso es una tanda de cuatro pedidos cada vez. Sin límite de tiempo, un
corte de internet dejaría ese disco sin tapa hasta reiniciar.

## 2026-12-30 · La unidad busca sola la carpeta de descargas

El instalador le escribía al encierro del servicio dónde está Descargas. Un paquete no puede: se instala para todas las
personas de la PC y el nombre cambia con el idioma. Ahora la unidad lo averigua antes de arrancar, fuera del encierro, y
deja dos enlaces en `~/.config/aesy` que el servicio no puede tocar. De paso se cerró una falla: sin carpeta de descargas
configurada, `xdg-user-dir` contesta la carpeta personal, y el servicio podía escribir en toda ella. `pruebas/servicio.sh`
prueba la unidad de verdad. Se descartó un generador de systemd: es otro programa que instalar para lo mismo.

## 2026-12-30 · Cómo se reparte

Los paquetes se compilan en un Ubuntu 24.04 descartable, para que sirvan desde la glibc 2.39, y para cualquier x86-64: sin
`BLOOD_CPU=generic` pedirían un procesador con AVX2. Un solo árbol da el .deb, el .rpm, la AppImage y el .tar.gz que usa el
AUR. Las herramientas son las de cada formato; `nfpm` ahorraba un archivo a cambio de bajar otro programa. La letra Rubik
viene al lado del programa y no se instala en el sistema.

La AppImage copia el servicio afuera y lo corre con el mismo encierro de systemd, en una unidad que dura hasta cerrar la
sesión. Correrlo desde adentro lo dejaba sin encierro. No hay Flatpak: su caja no deja usar el puntero virtual, el socket
de Hyprland ni el servicio de usuario.

El README principal está en inglés, porque es lo que se lee afuera, con el mismo en español al lado. La documentación
técnica sigue en español.

## 2026-12-30 · Dos fallas de la 0.1.0

**El certificado comprimido.** Dos PCs con el paquete publicado se emparejaban y después no volvían a unirse ni se pasaban
archivos, y al KDE Connect de otra PC tampoco le llegaban. El shim apagaba la
compresión de certificados con un `#ifdef`: en el Ubuntu donde se compila, con OpenSSL 3.0, la opción no existe y se salteaba sin
decir nada; en una PC con 3.2 o más, el certificado viaja comprimido, `check_wire` no lo ve y se corta como si fuera otro. Con el
teléfono no pasa. Falló cerrado: rechazaba al bueno. Ahora los dos valores se definen si faltan. Se escapó porque las pruebas de
red corrían con lo compilado en esta PC: `AESY_BIN` las corre con lo que se va a repartir, y eso pasa a ser parte de publicar.

**Dos caminos al mismo equipo.** Mientras falta un emparejado, la PC llama cada 30 s a las direcciones que conoce, menos a la que
está en uso. La Wi-Fi y Tailscale son dos direcciones del mismo teléfono: la otra recibía la llamada y la conexión se mudaba, 143
veces en una hora. Ahora el daemon recuerda qué equipo vio en cada dirección y no llama a las otras de alguien que está unido.
Eso solo sirve para callar: se sigue llamando únicamente a lo que escribió la persona y a lo que hoy es suyo en Tailscale (TS-1).
Si todos los que están entraron por la VPN, el anuncio general trae a la red local al que esté en ella. Límite: pasa mientras
falte alguien; si no, sigue por la VPN hasta la próxima vez que se una. `pruebas/dos-caminos.sh` cubre las dos fallas.

La primera versión del arreglo llamaba a direcciones recordadas para salir de la VPN, y podía llamar a una que ya no era de la
persona. Lo encontró la revisión, junto con dos huecos de la prueba: contaba como unido un TCP sin saludo, y sin los programas
pedidos usaba los instalados.

## 2026-12-30 · La historia de Git se agrupó

Los 224 commits anteriores a la 0.1.1 quedaron en 20, uno por cambio, y se subieron otra vez cuando nadie había clonado para
trabajar encima. El contenido de `v0.1.0` y `v0.1.1` es idéntico al de antes. Los códigos de commit que citan este archivo,
`docs/revisiones/` y `spikes/a-tls/REVISION.md` son de la historia anterior y ya no se encuentran. No se vuelve a reescribir lo
publicado.

## 2026-12-30 · El historial del portapapeles es el de la PC

Lo guarda el daemon y lo ven la ventana y el teléfono. Al revés no se puede: Android no deja leer el historial del teléfono, y
desde Android 10 una app solo lee lo copiado mientras está a la vista. Del teléfono aparece lo que pasó por Aesy.

Se descartó guardarlo en disco, porque dejaría contraseñas sin marcar en un archivo, y apoyarse en `cliphist`, porque dependería
de otro programa. El teléfono lo pide al abrir la página en vez de recibirlo siempre: así lo que se copia en la PC no viaja si
nadie lo mira. No se fija cuándo se copió cada uno: el orden alcanza.

La revisión encontró que en una sola lectura entraban cientos de pedidos de un texto grande y el servicio podía quedarse sin
memoria, y lo mismo valía para las carátulas desde la 0.1.0: ahora hay un tope por segundo. También, que elegir lo último de la lista no
copiaba nada si en el medio se había copiado una imagen o algo secreto.

## 2026-12-30 · Ocho íconos, y se elige cuál

Ale pidió un logo de formas translúcidas y poder cambiarlo. Son cuatro dibujos en dos estilos: cristal y clásico. Viene puesto el
colibrí de cristal; el hilo clásico es el de la 0.1, tal cual. Los escribe todos `iconos/generar.py`: el SVG de la PC, los de
Android y las muestras salen de la misma lista de planchas, así que no pueden quedar distintos.

En la PC van adentro de la ventana y el elegido se escribe en `~/.local/share/icons`, que el escritorio mira antes que el del
paquete. Volver al de fábrica borra el archivo. Un archivo sin la marca de Aesy no se toca, y `instalar.sh` acepta el cambiado.

Android no deja cambiar el ícono: lo que se puede es tener una entrada del lanzador por ícono y prender una sola. Por eso
`MainActivity` ya no está en el lanzador y hay ocho alias. Ninguno se puede sacar en una versión futura: a quien lo tenga elegido
se le iría la app del lanzador. El cambio se aplica al salir de la app: con ella a la vista, Android 16 cierra a los pocos segundos
la pantalla que se abrió desde la entrada apagada (visto en el emulador). Las notificaciones abren `MainActivity` y no la entrada,
que después del cambio ya no existe. El acceso directo de la pantalla de inicio puede perderse al cambiar, y la app lo avisa.

La marca viva de la ventana y la de la barra de estado no cambian con el ícono.

## 2026-12-30 · Elegir dónde se guarda lo que llega

En la PC la elige la ventana, con el diálogo del portal, y queda escrita en `~/.config/aesy/carpeta`, que el servicio no puede
tocar. Quien decide si sirve es la unidad, antes de arrancar y fuera del encierro: el servicio solo puede escribir en esa, y por
eso cambiarla lo reinicia. No valen la carpeta personal entera ni las que la contienen, las ocultas (desde un teléfono se podría
dejar algo que arranque solo) ni las temporales, que el servicio tiene aparte. Si no sirve o no está, como un disco sin montar,
todo sigue llegando a Descargas y la ventana lo dice.

Se descartó pedírselo al servicio por el IPC: sería el encerrado eligiendo su encierro. Mientras se pasa un archivo no se puede
cambiar, porque reiniciar lo cortaría. El historial del portapapeles también se pierde, porque vive en memoria.

En Android la elige la persona en el selector del sistema, que le da a Aesy permiso sobre esa sola carpeta. Android no deja elegir
Descargas entera, así que hay un botón para volver a Descargas/Aesy. Lo que baja lleva otro nombre hasta que está completo. El
permiso de la anterior se devuelve cuando el servicio vuelve a arrancar, porque algo que esté bajando todavía lo necesita.

La revisión encontró que Android puede dar el mismo nombre a dos archivos iguales que terminan juntos, y que cambia signos como `:`
en los nombres de carpeta: buscándola con el original se hacía una por archivo. Queda sin resolver, por raro: si se saca la tarjeta
en medio de una bajada, el pedazo queda ahí con nombre oculto. Y si en la carpeta elegida ya hay un archivo llamado como la que
llega, cada archivo cae en una carpeta numerada; no se pierde nada.

## 2026-12-30 · Un agente de IA solo pregunta

`aesy mcp` va dentro del programa de terminal y habla con el servicio por el mismo socket: nada nuevo en el servicio. Junta lo
que manda `watch` con `aesy.model` y corta al llegar la respuesta a una orden que no existe, con 5 s de plazo por `Poll` (las
tareas de Blood piden que todos los servicios sean `shareable`, y estos no lo son).

Solo lee, y está apagado hasta que exista `agente.json` (AG-1 a AG-6). Se descartaron las herramientas para contestar o mandar:
un aviso es texto de un desconocido y podría dirigirlas.

La especificación vigente (2026-07-28) sacó `initialize` y `ping` y pide `server/discover` con la versión en cada pedido. Se
sirven las dos formas: la nueva, y el saludo de 2025-11-25 y 2025-06-18, que es el que usan los clientes de hoy. Las anteriores
a esas no: 2025-03-26 obliga a aceptar lotes.

## 2026-12-30 · Pantalla y cámaras sin cable

Ale lo pidió. `adb` ya hace lo difícil: desde Android 11 el teléfono se anuncia en la red, la conexión va cifrada y, una vez vinculado,
`adb` se conecta solo cuando la depuración inalámbrica está encendida. A la ventana le faltaba vincular y tener paciencia, porque un
teléfono por Wi-Fi tarda unos segundos en aparecer. Las reglas están en SC-4.

Se descartó `adb tcpip`, que anda en cualquier Android pero deja un puerto sin cifrar hasta que se reinicie. También se descartó el QR,
que obliga a dibujar uno para ahorrar seis números. Tampoco se pide la dirección a mano: si la red no deja pasar los anuncios, queda
`adb pair` en una terminal, y después la ventana lo ve igual.

La revisión de Codex encontró que, recién vinculado un teléfono, se abría cualquier otro que estuviera enchufado. Ahora se espera al
que `adb` dice que vinculó. También que apagar el permiso justo cuando `adb` contestaba no frenaba la apertura, desde la 0.2.0: se
vuelve a mirar antes de abrir. Y desemparejar un equipo ahora le saca el permiso de pantalla. Sigue como estaba: si hay un solo
teléfono conectado se abre ese, aunque la tarjeta sea de otro, porque Android no dice cuál es el emparejado.

De paso apareció un error de la 0.3.0: al mover las tarjetas cambió dónde vive el campo de «Responder» y nadie le avisó a quien le da
el foco. Ahora los dos usan la misma función, y una prueba dibuja la ventana y busca cada campo.

## 2026-12-31 · Carpetas compartidas, con mensajes propios

Ale eligió «solo las carpetas que elija». Las reglas son CA-1 a CA-6.

KDE Connect usa SFTP: el teléfono levanta un servidor SSH y la PC lo monta. Se descartó: pide otro servidor y otra clave en cada lado,
montarlo no se puede desde el encierro del servicio, y un disco montado promete borrar y renombrar. Acá pedir una lista es un mensaje, y
el archivo viaja por el canal que ya existía, con su certificado fijado, su suma y sus permisos. Con KDE Connect oficial no anda.

Se comparte carpeta por carpeta y se puede dejar archivos, no solo mirar. Eso obliga a que el encierro de systemd deje escribir ahí, y por
eso cambiar la lista reinicia el servicio. La decisión de qué se muestra vive en `core` (`may_share`) y se toma en cada pedido; la unidad
repite la misma regla porque corre antes que el servicio y no le cree.

`std` de Blood no tiene `openat`. Se abre `/proc/self/fd/N/<nombre>` sin seguir el último enlace, que en Linux es lo mismo: parte de la
carpeta ya abierta y no de una ruta que alguien pudo cambiar.

## 2026-12-31 · Varias cosas y carpetas enteras en un pedido

Un pedido nombra hasta 1000 cosas y cada una puede ser una carpeta. La cola no guarda el árbol: guarda la carpeta y la abre cuando
le toca, de a un paso por vuelta, así un árbol enorme no frena al servicio ni abre archivos de más. Se descartó recorrerlo al
recibir el pedido (frena al único hilo y muestra una foto vieja) y comprimirlo (hay que escribirlo entero antes de mandar).
El cupo es de 10000 por equipo, sin tope compartido: los equipos emparejados son pocos y ninguno puede dejar sin lugar a otro.

## 2026-12-31 · Marcar, ordenar y agrandar las carpetas en la ventana

Lo pidió Ale antes de la 0.4.0. Un clic marca, dos abren, y mantener apretado 400 ms enciende el modo de marcar: desde ahí cada clic
suma o saca hasta que no queda nada marcado. Arrastrar hace el marco, también si se empieza sobre un renglón, porque en la lista no hay
lugar vacío. Ctrl, Mayúsculas, Ctrl+A, Espacio y Escape hacen lo de cualquier explorador, y con el teclado Enter abre.

El panel grande flota **adentro** de la ventana. Una segunda ventana del sistema se descartó: Hyprland la pondría en mosaico, y habría dos
lugares mostrando la misma carpeta. Mientras está abierto, lo que se anima detrás del velo descansa: con cien fichas quietas la
ventana mide 0,0 % de CPU.

Lo marcado viaja en un solo pedido, `{"take":[carpeta],"names":[…]}`, y puede tener carpetas enteras: quien comparte las recorre. La
alternativa, que quien pide las recorra, multiplica los mensajes y ve la carpeta en momentos distintos.

En vidrio se invirtió qué tapa más: ahora el panel del medio es lo más transparente, y la barra es del tono de las tarjetas. Con un
fondo casi negro, como el de Ale, una barra más oscura que el panel no se distinguía de nada.
