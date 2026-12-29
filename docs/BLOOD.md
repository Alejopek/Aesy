# Cómo le fue a Blood

Registro honesto, actualizado al cerrar cada etapa. Versión: 0.0.26.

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
  fuera del paquete. Se resolvió con un compilador envuelto (`spikes/b-ui/wgpu-clang`).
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
