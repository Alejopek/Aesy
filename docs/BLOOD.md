# Cómo le fue a Blood

Registro honesto, actualizado al cerrar cada etapa. Versión: 0.0.26.

## Etapa 1: la primera versión

### El veredicto, corto

Blood **sirvió** para una aplicación real de red, con daemon, interfaz de escritorio y app de Android, y el 66 %
del código propio está en Blood. Lo mejor fue `core/`: el mismo código decide en la PC y en el teléfono, sin
tocar un socket. Lo peor son los bordes: lo que `std`, `pkg/ui` y Blood Native todavía no cubren obliga a
escribir C o Kotlin, y las reglas de préstamo de los closures cuestan más de lo que enseñan.

### Salió bien

- **Un solo cerebro en dos sistemas.** `core/` no declara `needs`: recibe bytes y hora, y devuelve acciones. El
  daemon lo enlaza y Android lo carga por JNI, sin C en el medio. Los permisos y el emparejamiento se
  escribieron una vez.
- **Protocolos enteros en Blood puro.** D-Bus, PulseAudio, MPRIS y los avisos del escritorio son bytes sobre un
  socket y no necesitaron ningún shim.
- **Los programas son chicos y quietos.** El daemon pesa 1,3 MB, usa 12 MB de memoria y no gasta CPU en reposo.
- **`verify.property` y `--fuzz` en el compilador.** Los parsers de red se probaron con entradas al azar sin
  sumar ninguna herramienta.
- **Lanzar programas y no esperarlos.** `spawn_io` da un hijo lineal: el compilador no deja olvidarse de cerrarlo. La
  ventana habla con `adb` y `scrcpy` sin un hilo aparte.
- **Leer formatos binarios.** Las tablas de una fuente TrueType, con sus ligaduras, salieron andando a la primera.
- **`blood check` en menos de un segundo** y mensajes que dicen el arreglo. Escribir de a poco funciona.
- **Probar la interfaz sin pantalla.** `native.Test` y `ui` dejan tocar, escribir y leer lo dibujado en
  milisegundos. La vista previa web de Blood Native mostró un error que las pruebas no podían ver: suponíamos
  mal cómo llega la respuesta de un módulo, y las pruebas repetían el mismo supuesto.

### Costó

- **Closures y préstamos.** No se guarda en una variable un closure que captura, no se mueve lo capturado y los
  parámetros mutables se anotan distinto que en una función. Se aprende a pedir copias.
- **`.Some` y `.None` necesitan tipo esperado**, las listas literales también, y `a == .Some(x)` mueve `x`.
- **Fallas dichas a medias en `Vec`.** `remove`, `pop` e `insert` obligan a atender un `NotFound` aunque el
  índice venga de un `for` sobre la misma lista.
- **No hay enteros de 128 bits**, ni crear carpetas de una vez, ni pasar descriptores por un socket, ni reservar
  lugar para un archivo sin escribirlo.
- **Un paquete local no entra en Blood Native.** Genera un `workspace.blood` con tres miembros fijos, y Blood no
  acepta carpetas de afuera ni enlaces. Copiamos el código antes de compilar (`mobile/compartir.sh`).
- **Blood Native da un solo dedo.** El touchpad necesita dos y tres: es una vista en Kotlin.
- **`View.switch` no se puede nombrar.** No acepta nombre ni estado para el lector de pantalla, y su pista apagada
  sigue el modo del sistema y no la paleta: con el teléfono en claro no se veía. Los interruptores son propios.
- **`env.keyboard` no cuenta la barra de navegación.** En Android hay que sumarle `env.bottom`, o lo que va
  arriba del teclado queda tapado. No está en la guía.
- **`pkg/ui` en Linux:** no recibe archivos arrastrados (shim de 448 líneas), pide cuadros sin parar si se usa
  `sh.frame()`, admite 256 trazos por lienzo, y no tiene lector de pantalla ni método de entrada. Las dos
  últimas son una falta de accesibilidad que Aesy hereda.
- **Más bordes de `pkg/ui` en Linux.** No dibuja emojis: hubo que leer la fuente a mano (240 líneas de Blood). No
  ofrece ventana transparente: hizo falta un shim. Un lienzo que se pasa de 128 triángulos o 256 trazos pierde piezas
  **sin avisar**, así que hay una prueba que cuenta. No se puede correr un nodo de lugar al dibujarlo, solo escalarlo.
- **Blood Native: el SVG no tiene recorte ni gradientes**, y los resortes no avanzan en las pruebas con `t.wait`, solo con
  `t.frame()`.
- **Repartir un binario.** Por defecto compila para `x86-64-v3`, y en una PC sin AVX2 se corta sin explicar por qué: para
  publicar hace falta `BLOOD_CPU=generic`. `pkg/ui` toma como archivo un nombre de letra que tenga `/`, y ahí no acepta grosor
  variable: van tres archivos de Rubik. Y sin una pantalla a la que conectarse, su bucle gira sin fin en vez de fallar.
- **`?? return {` se lee como «devolvé este bloque».** `match x ?? return { … }` da un error en otro renglón, y arrastra
  diez más en otros archivos. Se separa en dos líneas.
- **No hay forma cómoda de recorrer un objeto JSON** cuyas claves no se conocen.
- **No hay nadie a quien preguntarle.** Ningún modelo conoce el lenguaje: todo sale de `blood guide`, `blood map`
  y leer la fuente. Alcanza, pero se paga en cada función nueva.

### Bugs encontrados

| Bug | Caso mínimo | Qué hicimos |
|---|---|---|
| El compilador se corta con `FillOccupied` al compilar un programa que `check` acepta | `blood-bugs/001-build-fill-occupied` | Reescribir la expresión |
| Blood Native 0.2.2: al recompilar tras cambiar solo `.blood`, la app abre **en blanco** y el motivo queda solo en `logcat` | `blood-bugs/002-blood-native-bundle-viejo` | Rehacer siempre el JavaScript y comprobar que las dos mitades coincidan |

No se abrió ningún issue.

### Porcentaje de código en Blood

Líneas con contenido, sin pruebas, sin lo generado y sin los programas de prueba.

| Parte | Blood | Otro |
|---|---:|---:|
| `core/`, `model/`, `theme/`, `sound/` | 3315 | 0 |
| `daemon/`, `cli/` | 2445 | 0 |
| `linux/` | 4167 | 0 |
| `desktop/` | 3128 | 0 |
| `native/` | 314 | 1770 C |
| `mobile/src`, `mobile/bridge` | 2251 | 33 Java |
| `mobile/modules` | 0 | 6260 Kotlin |
| **Total** | **15620 (66 %)** | **8063** |

Casi todo lo que no es Blood está en Android: servicio, TLS, avisos, archivos y sesiones multimedia.

### Mediciones

En la PC, con dos Aesy en una red virtual (`pruebas/`), y con el Redmi (Android 16, HyperOS 3) por el Wi-Fi de casa,
con la PC en 2,4 GHz.

| Objetivo | Resultado | Cumple |
|---|---|---|
| CPU del daemon en reposo < 0,5 % | 0,000 % en 30 s, unido a otro | Sí |
| Memoria del daemon < 40 MB | 11,8 MB; 12,5 MB después de 120 archivos | Sí |
| Ventana oculta: 0 cuadros | 0 | Sí |
| Ventana visible sin perder cuadros | 60 por segundo enviando. Con todo en movimiento, 4,5 % de un núcleo; en «Ahorro», 0,1 % | Sí |
| Entrada remota p95 < 20 ms | 0,21 ms, sin Wi-Fi ni pantalla en el medio. Desde el touchpad del Redmi, 12 ms | Sí |
| Transferencia >= 80 % de iperf3 | 99, 98 y 97 % en enlaces virtuales de 100, 400 y 800 Mbit/s con 4 ms de ida y vuelta. Redmi: 84 a 104 Mbit/s de ida y 83 a 95 de vuelta, contra 92 a 102 de TCP pelado | Sí |
| Reconexión < 3 s | 40 ms si el otro reinicia, 680 ms si se corta la red. Redmi: 74 a 321 ms al reiniciar la PC, 20 de 20 | Falta cortar el Wi-Fi del teléfono |
| Resistencia, 8 h | Dos Aesy en esta PC, 5561 cortes y vueltas a unirse: ninguno falló. La memoria pasó de 13,4 a 9,1 MB y los archivos abiertos siguieron en 9. La peor vuelta tardó 6,6 s, en el tramo en que la PC se quedó sin memoria (08:07); antes, 60 ms. Es el servicio compilado a las 06:39, no el publicado, que tiene cambios posteriores | Sí |

La ventana usa 48 a 79 MB (PSS), contra 161 de la prueba B, y abre en 142 ms. Aparte, en una placa integrada la memoria de
video sale de la RAM: 45 a 80 MB, contra 221 a 247 con la `wgpu-native` publicada. Con todo en movimiento a 1808x1018 usa 5 %
de un núcleo y 10 a 14 % de la placa; oculta o sin foco, cero. El daemon, 3 a 7 MB; `kdeconnectd` en la
misma PC, 21 MB.

La app en el Redmi, abierta y en movimiento: 49 % de un núcleo y 163 MB; en segundo plano, 0,14 %. Con el SVG de Blood
Native gastaba 90 a 99 % y la memoria subía sola hasta 546 MB, porque arma una imagen entera en cada cuadro. De lo que
queda, el código en Blood es cerca del 7 %: el resto es lo que cuesta presentar un cuadro.

Una noche con el Redmi por Wi-Fi: 2 h 50 min sin perderlo, 10 a 12 MB y 0,02 % de CPU.

El 31/12, con la PC y el Redmi en casa pero unidos por Tailscale: un pedido de Aesy va y vuelve en 40 ms (p95 138) si se mandan seguidos
y en 351 ms (p95 435) si se manda uno por segundo, porque el Wi-Fi del teléfono se duerme entre medio. A la red pelada le pasa lo
mismo: 12 y 149 ms por Wi-Fi, 10 y 102 por Tailscale. El servicio, 11,4 MB (PSS) y 0,02 % de CPU. La ventana 0.3.0 y la de prueba dan
igual: 30 a 35 MB con contenido y 64 en uso real; 5 % de un núcleo con todo en movimiento, 10 % si además pasa un archivo, 0 en
«Ahorro» y «Quieto» en reposo. Sin medir: fuera de casa, con datos móviles.

La app 0.2.0 en el Redmi, el mismo día: abierta, 63 % de un núcleo, 48 cuadros por segundo y 192 MB (PSS); se reparten casi en tercios
el código en Blood (24), el hilo que dibuja (24) y el de la interfaz (20). En segundo plano, 0,03 % en 40 s y 129 MB.

## Fase 0

### Salió bien

- **Los mensajes del compilador enseñan el lenguaje.** Señalan la línea, explican la regla y suelen dar el
  arreglo ("`while true` siempre tiene tipo `()`: escribí `loop`"). Con la guía incluida en el binario
  alcanzó para escribir red, FFI e interfaz sin ejemplos previos.
- **Los tipos lineales encontraron una fuga real.** El checker rechazó una prueba que no liberaba las
  sesiones de OpenSSL si algo fallaba en el medio. En C eso compila.
- **FFI sin código intermedio.** Un `extern service` y `c_sources` en el manifiesto compilan y enlazan el
  shim. Los slices pasan como puntero y largo sin `Unsafe`.
- **Los efectos muestran quién toca la red.** `protocol.blood` no declara `needs`, así que no puede abrir
  un socket ni leer el reloj. Es la frontera que buscamos para `core/`.
- **Los tres símbolos JNI se exportan sin C.** `core` corre como `cdylib` en arm64 y pesa 99 KB.
- **La interfaz rinde.** 60 cuadros por segundo sin perder ninguno, y cero cuando no se ve.

### Costó

- **Versiones que no se alinean.** Blood Native 0.2.2 pide Blood 0.0.23 y la API de layer-shell existe
  desde 0.0.26, con tres días de diferencia. Hubo que forzar la versión.
- **La receta de wgpu de `pkg/ui` no sirve si `ui` es una dependencia externa.** Blood rechaza headers
  fuera del paquete. Se resolvió con un compilador envuelto (`native/wgpu/wgpu-clang`).
- **`ui.app.Runner` no expone las opciones de layer-shell.** Se llama al símbolo interno
  `blood_linux_stage_layer`, que puede cambiar sin aviso.
- **Clang 23.1.4, el de Arch, compila mal algunos bucles con `-O2`.** Blood lo avisa. Se compila con Clang 22.
- **La memoria de la interfaz es alta:** 161 MB residentes, casi todo de wgpu y Vulkan. El daemon no lo enlaza.
- **El JSON de la biblioteca admite 128 niveles** y nuestro límite es 16, así que contamos el anidamiento
  aparte. Falta ver si alcanza con `std.json.check_depth_at`, que recibe una profundidad inicial.
- **Un error silencioso nuestro.** `Env.arg(0)` es el primer argumento, no el programa. Pedir el 1 dio
  `None`, se usó el destino por defecto y el anuncio salió a toda la red.

### Bugs encontrados

Ninguno del compilador hasta ahora.

### Porcentaje de código en Blood

Líneas de producto, sin pruebas ni scripts de medición.

| Prueba | Blood | Otro | Blood |
|---|---:|---:|---:|
| A. TLS y emparejamiento | 584 | 502 C | 54 % |
| B. Interfaz | 247 | 0 | 100 % |
| C. Android | 123 | 195 Kotlin | 39 % |
| **Total** | **954** | **697** | **58 %** |

### Mediciones

**A, con el Redmi y KDE Connect 1.37.8** (`spikes/a-tls/evidencia/telefono-real.txt`)

| Paso | Resultado |
|---|---|
| TLS mutuo y emparejamiento con código | Bien, el mismo código en los dos lados |
| Ping en los dos sentidos | Bien |
| Segunda conexión con el certificado fijado | Bien, sin volver a emparejar |
| Del anuncio a la sesión TLS lista, en esa reconexión | 225 ms |

**C, con el Redmi, Android 16, HyperOS 3** (`spikes/c-android/informe.md`)

| Dato | Resultado |
|---|---|
| Pantalla apagada y sin cable | 32,1 min, 386 latidos, 0 cortes |
| Demora de respuesta | p50 77 ms, p95 234 ms, máximo 2683 ms |
| Tamaño del APK y de `core` | 29,6 MB y 99 KB |

**B, en Iris Xe, 1920x1080 a 60 Hz, Hyprland 0.57.1** (`spikes/b-ui/medir.py` y `medir_solo.py`)

| Estado | Cuadros | CPU de un núcleo, ventana y panel |
|---|---|---:|
| Reposo, latiendo | unos 23 por segundo | 3,8 % |
| Transferencia | 60 por segundo, máximo 18,1 ms, 0 perdidos en 182 | 10,2 % |
| Oculta por la app | 0 en 8 s | 0,4 % |
| Tapada por Hyprland | 0 desde los 0,57 s que dura la animación de salida | sin medir |
