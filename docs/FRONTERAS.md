# Código que no es Blood

Todo lo que se pueda escribir en Blood va en Blood. Cada excepción justifica su existencia acá, es chica y
tiene pruebas propias.

| Pieza | Lenguaje | Líneas | Por qué no es Blood | Pruebas |
|---|---|---:|---|---|
| `native/tls` | C | 555 | `pkg/tls` solo habla TLS 1.3, no autentica certificados de cliente y no está auditado. `tls.openssl` es solo cliente. Trabaja en memoria: no abre sockets | `native/tls/test.sh`, con ASan, UBSan y fuzzing |
| `native/wayland` | C | 705 | Puntero, teclado y portapapeles piden pasar descriptores por el socket de Wayland, y `std` no sabe hacerlo | `native/wayland/test.sh`, `pruebas/escritorio.sh` |
| `native/drop` | C | 448 | `pkg/ui` no recibe lo que se arrastra desde otra ventana en Linux | `native/drop/test.sh` |
| `native/glass` | C | 62 | `pkg/ui` pide siempre una ventana opaca y no deja elegir otra cosa. Cambia dos valores de lo que ya le pasa a wgpu | Falta: necesita placa y compositor. Se mira a mano en un Hyprland de prueba |
| `native/wgpu` | — | 1 | `wgpu-native` reserva 220 MB de video y no deja elegir. No es código nuestro: es su versión publicada con una línea cambiada y solo con Vulkan | Se mide con la ventana abierta |
| `mobile/modules` | Kotlin | 6260 | Android exige sus propias clases para servicios, permisos, avisos, sesiones multimedia y tiles, y la clave vive en Android Keystore. El touchpad es una vista nativa: Blood Native entrega un dedo por vez y descarta los otros. `AesyInk` pinta los contornos que calcula Blood: el dibujo de Blood Native en Android gastaba un núcleo entero | `test.sh` y `test-touchpad.sh` |

El puente con Android (`mobile/bridge`) no tiene C: Blood exporta los símbolos JNI. Tampoco lo tienen D-Bus,
PulseAudio, MPRIS ni los avisos del escritorio, que son bytes sobre un socket.

Llamadas al sistema que `std` no ofrece y se declaran desde Blood, sin shim: `setsockopt` (compartir el puerto UDP 1716 con KDE Connect) y `fallocate` (reservar el lugar de
un archivo antes de recibirlo) e `inotify` (seguir los colores de Caelestia desde la ventana).

Programas externos que se ejecutan sin reimplementar, siempre desde la ventana y con argumentos fijos: `adb` y `scrcpy`;
`curl`, solo al tocar «Buscar actualización», porque trae TLS y certificados y así Aesy no necesita un cliente de internet
propio. `sshfs`, cuando haga falta.

Se habla con tres programas ajenos por un protocolo que no prometen mantener. Si cambia, no se entiende la respuesta y
Aesy sigue como si no estuvieran:

- **Quickshell** (`qs ipc`), para saber qué reproductor eligió la persona en Caelestia. MPRIS no lo dice.
- **Hyprland** (su socket de órdenes), para mandarle a scrcpy el atajo que rota la imagen. Aesy no le pide nada más.
- **Tailscale** (LocalAPI, `/localapi/v0/status`), para encontrar al teléfono fuera de casa sin escribir su dirección.
