# Código que no es Blood

Todo lo que se pueda escribir en Blood va en Blood. Cada excepción justifica su existencia acá, es chica y
tiene pruebas propias.

| Pieza | Lenguaje | Por qué no es Blood | Pruebas |
|---|---|---|---|
| `native/tls` | C | `pkg/tls` solo habla TLS 1.3, no autentica certificados de cliente y no está auditado. `tls.openssl` es solo cliente | `native/tls/test.sh` |
| `mobile/modules` | Kotlin | Android exige sus propias clases para servicios, permisos y tiles | Fase 0, prueba C |

Programas externos que se ejecutan sin reimplementar: `adb`, `scrcpy`, `sshfs`.
