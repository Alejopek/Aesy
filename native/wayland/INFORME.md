# Wayland para Aesy

El shim usa C para pasar los descriptores del mapa de teclado y de los pipes por el socket de
Wayland. La interfaz pública está en `aesy_wayland.h`. No crea hilos ni llama a Blood. El daemon
debe comprobar permisos antes de usar cada función y antes de enviar un cambio de portapapeles.

## Cómo enlazar

Compilar `aesy_wayland.c`, `keyboard.c`, `clipboard.c` y los cuatro `generated/*.c` como C23.
Enlazar `-lwayland-client -lxkbcommon -lm`. La conversión a coordenadas 24.8 usa `round`.
Solo las pruebas usan `libwayland-server`. El mapa requiere los datos de XKB de evdev y US.

Los XML en `protocols/` conservan sus licencias. Se descargaron
[virtual-keyboard](https://gitlab.freedesktop.org/wlroots/wlroots/-/raw/master/protocol/virtual-keyboard-unstable-v1.xml),
[virtual-pointer](https://gitlab.freedesktop.org/wlroots/wlr-protocols/-/raw/master/unstable/wlr-virtual-pointer-unstable-v1.xml)
y [wlr-data-control](https://gitlab.freedesktop.org/wlroots/wlr-protocols/-/raw/master/unstable/wlr-data-control-unstable-v1.xml).
El XML de ext viene de `/usr/share/wayland-protocols/staging/ext-data-control/` (1.50).
`generate.sh` reproduce los archivos versionados con wayland-scanner 1.26.0 y normaliza los
espacios finales. Solo hace falta al actualizar protocolos.

## Decisiones y límites

- `open` espera hasta 2 s por el registro tras conectar. Toma el primer asiento y usa la versión 1
  de cada protocolo. Si falta el asiento, el puntero todavía admite uno implícito. Para detectar
  nuevos dispositivos globales hay que reabrir. El evento `finished` apaga el bit de portapapeles.
- El daemon vigila un solo descriptor con `poll(POLLIN)`. `dispatch` consulta epoll sin espera,
  procesa primero la selección y después los pipes. Solo vigila EPOLLOUT del compositor cuando
  quedan solicitudes por enviar. En ese caso devuelve E_BUSY al intentar iniciar otra operación.
  El límite de los buffers de libwayland es 512 KiB.
- El mapa US es exclusivo del teclado virtual. Se buscan códigos físicos y máscaras en XKB,
  se compila el mapa completo y se sella el memfd contra escritura y cambios de tamaño.
  Unicode usa los códigos evdev 200 a 247, que en el mapa son teclas multimedia que Aesy nunca
  emite. No pasa de ahí porque [X11](https://www.x.org/releases/X11R7.7/doc/xproto/x11protocol.html)
  solo admite códigos de 8 a 255 y XKB suma 8: por encima, una aplicación en XWayland no recibe la tecla.
  Se asignan hasta 48 caracteres distintos por tanda, ordenados para no guardar en el mapa la
  secuencia tecleada. El compositor y quienes reciban el mapa pueden conocer ese conjunto.
  Cada pulsación se encola junto con la liberación de tecla y modificadores.
- `type` valida hasta 4096 bytes por llamada antes de emitir la primera tecla. Para textos más
  largos hay que dividir en límites de caracteres UTF-8. El contrato detalla los controles
  admitidos. Para Ctrl+C se pasa `c` minúscula y AESY_WL_CTRL. Una mayúscula agrega Shift.
- Se prefiere ext a wlr. Solo se lee la selección regular, en UTF-8 validado. Una selección
  reemplaza cualquier lectura y resultado pendiente. Vacío y ausencia de novedad devuelven 0.
  Una marca MIME aleatoria por conexión evita pedir las ofertas propias. Un gestor que vuelva
  a publicar el texto sin esa marca puede producir un cambio nuevo.
- EN-3 se comprueba antes de pedir texto. Si existe la marca de KDE, se consulta por separado.
  Un indicador vacío, truncado en un prefijo de `secret`, con ese valor o que lo prolonga,
  mayor de 64 bytes, fallido o vencido descarta la oferta.
- Hay un buffer de entrada de 1 MiB y se prueba el exceso con un byte en la pila. La fuente
  propia conserva hasta 1 MiB para cuatro escrituras concurrentes sobre pipes. Cancelar o
  reemplazar la fuente cierra sus envíos. Cada transferencia tiene 2 s absolutos sin renovación,
  incluido el indicador. Se bloquea SIGPIPE solo durante la escritura en el hilo que llama,
  preservando la máscara y las señales ya pendientes.

## Mediciones

Linux x86-64, Clang 22.1.8 de `/usr/lib/llvm22/bin/clang`, libwayland 1.26.0 y libxkbcommon
1.13.2. El script elimina WAYLAND_SOCKET y fija WAYLAND_DISPLAY a un socket propio en un
XDG_RUNTIME_DIR temporal. El servidor de prueba corre en otro proceso. La prueba incluye
compilación a -O2, ASan, UBSan, -Wall, -Wextra, -Wshadow, -Wconversion y -Werror.

```text
$ time native/wayland/test.sh
OK movimiento, ejes, botones y frames. XKB sellado, ASCII, Unicode, Ctrl+C y teclas
OK EN-3 plazos simultáneos de lectura y escritura en 2000 ms
OK EN-3 ext, secreto sin pedir texto, 1 MiB, reemplazo, sin eco y SIGPIPE
OK wlr sin ext, lectura y escritura sin eco, sin puntero ni teclado
OK sin protocolos y desconexión del compositor durante una lectura
OK RE-1 stderr vacío

real    0m3.468s
user    0m1.242s
sys     0m0.221s
```

El compositor comprobó 436 pulsaciones y sus liberaciones, incluidos los 95 ASCII imprimibles,
`ñá€日😀`, repeticiones y 100 caracteres distintos en una sola llamada. Interpretó los códigos
con libxkbcommon y comprobó los sellos. En portapapeles se probaron 1 MiB exacto en ambos
sentidos, 1 MiB + 1, UTF-8 inválido, un lector cerrado con SIGPIPE por defecto, una lectura ya
parcial al cambiar de selección y dos transferencias trabadas a la vez. La oferta secreta se
destruyó sin solicitud de texto. La alternativa wlr ofreció texto solo como UTF8_STRING.

El análisis estático de Clang terminó sin diagnósticos. Se regeneraron los protocolos sin
diferencias. La biblioteca compartida enlazó sin sanitizers con `-Wl,-z,defs` y `nm -D`
mostró únicamente las 12 funciones públicas.

## Pendiente

No se abrió la sesión real de Hyprland. Quedan por medir la compatibilidad con aplicaciones
reales y XWayland, la integración con Blood y la recuperación del daemon al cambiar de asiento
o perder el compositor. No se simuló agotamiento de memoria o descriptores ni saturación
del socket del compositor. Las bibliotecas del sistema no se instrumentaron. Falta la revisión
independiente de Claude y Antigravity. La documentación de fronteras y el workspace quedaron
fuera de esta tarea.
