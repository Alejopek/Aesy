# Código que no es Blood

Todo lo que se pueda escribir en Blood va en Blood. Cada excepción justifica su existencia acá, es chica y
tiene pruebas propias.

| Pieza | Lenguaje | Líneas | Por qué no es Blood | Pruebas |
|---|---|---:|---|---|
| `native/tls` | C | 555 | `pkg/tls` solo habla TLS 1.3, no autentica certificados de cliente y no está auditado. `tls.openssl` es solo cliente. Trabaja en memoria: no abre sockets | `native/tls/test.sh`, con ASan, UBSan y fuzzing |
| `native/wayland` | C | 705 | Puntero, teclado y portapapeles piden pasar descriptores por el socket de Wayland, y `std` no sabe hacerlo | `native/wayland/test.sh`, `pruebas/escritorio.sh` |
| `native/drop` | C | 448 | `pkg/ui` no recibe lo que se arrastra desde otra ventana en Linux | `native/drop/test.sh` |
| `mobile/modules` | Kotlin | 4400 | Android exige sus propias clases para servicios, permisos, avisos, sesiones multimedia y tiles, y la clave vive en Android Keystore. El touchpad es una vista nativa: Blood Native entrega un dedo por vez y descarta los otros | `test.sh` y `test-touchpad.sh` |

El puente con Android (`mobile/bridge`) no tiene C: Blood exporta los símbolos JNI. Tampoco lo tienen D-Bus,
PulseAudio, MPRIS ni los avisos del escritorio, que son bytes sobre un socket.

Llamadas al sistema que `std` no ofrece y se declaran desde Blood, sin shim: `setsockopt` (compartir el puerto UDP 1716 con KDE Connect) y `fallocate` (reservar el lugar de
un archivo antes de recibirlo) e `inotify` (seguir los colores de Caelestia desde la ventana).

Programas externos que se ejecutan sin reimplementar: `adb`, `scrcpy`, `sshfs`.
