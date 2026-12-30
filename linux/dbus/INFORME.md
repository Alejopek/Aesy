# Informe: `aesy.dbus`

Biblioteca D-Bus sin E/S en Blood (`linux/dbus/`, paquete `aesy.dbus`, `caps: []`). No abre sockets, no usa `std.Map`/`std.Set` y no registra contenido (RE-1).

## Decisiones y ajustes de API

- **`Broken` como `enum`:** `InvalidAuth`, `TooLarge`, `BadHeader`, `BadBody`, `BadSignature`, `BadValue`, `Unsupported`. Permite distinguir la causa sin texto libre ni registros.
- **`Value.Variant(Box<Value>)`:** usa `std.Box<Value>` para mantener chico el tamaño del `enum`. La lectura de `a{sv}` con `Value.get(clave)` recorre la lista acotada de entradas (sin mapas) y desenvuelve el `Variant` externo; si adentro había otro `Variant`, lo deja intacto.
- **Validación al escribir (`fails { Broken }`):** `Bus.call`, `Bus.reply`, `Bus.refuse` y `Bus.signal` devuelven `fails { Broken }` para que la validación de salida (rutas, UTF-8, NUL, firmas, profundidad, tamaños, serial distinto de 0) no corte nunca el programa. En `Bus.call` antes de `OK`, se codifica el mensaje al encolarlo para detectar errores en ese momento.
- **Sin descriptores Unix:** el tipo `h` en firmas y el campo de cabecera `UNIX_FDS` (código 9) se rechazan con `Broken.Unsupported`.
- **Lectura y escritura:** acepta little endian (`'l'`) y big endian (`'B'`), y escribe siempre en little endian. Los límites (mensaje 4 MiB, arreglo 2 MiB, anidamiento total 32 niveles incluyendo `Variant`, firma 255 bytes, línea de autenticación 16 KiB, 65536 valores por mensaje) se comprueban antes de reservar memoria y con aritmética segura.
- **Relleno y tipos:** verifica relleno en cero (incluido el relleno posterior al largo 0 en arreglos vacíos como `a(ii)`), UTF-8 válido sin NUL embebidos, booleanos 0/1, rutas y firmas válidas, y coincidencia exacta entre cuerpo y firma.
- **Paquete auxiliar `linux/dbus/probe`:** programa mínimo que usa `std.os.unix_connect` para la prueba de integración en `linux/dbus/test.sh`, manteniendo `aesy.dbus` con `caps: []`. Se agregó como miembro de `workspace.blood`.

## Qué se midió y pasó

- `blood --json check linux/dbus`: `ok: true`, 0 diagnósticos.
- `blood test linux/dbus`: 9/9 pruebas aprobadas (vectores a mano de alineación de todos los tipos básicos, arreglo vacío de estructuras `a(ii)` con relleno a 8, `a{sv}` con ayudas y variante dentro de variante, mensaje big endian escrito a mano, llegada de a un byte y varios mensajes juntos con cola antes de auth, entradas hostiles y límites, `peek_frame_len`, propiedad de ida y vuelta con `verify.property` de 300 ensayos).
- `blood test linux/dbus --fuzz 60s -k 'fuzz lector dbus'`: **63 307 casos**, corpus 157, 1563 aristas, **0 fallos** (en VM).
- `linux/dbus/test.sh` (contra `dbus-daemon` privado en carpeta temporal con `--config-file` propio): autenticó con `AUTH EXTERNAL`, recibió `:1.0`, pidió `org.aesy.Probe`, comprobó `GetNameOwner`, se suscribió con `AddMatch`, se envió una llamada con `a{sv}`, la respondió, recibió la señal `Ping` y terminó en ~1 s (`ok name=:1.0`).

## Qué no se probó

- No se probó contra el bus real de la sesión ni del sistema (prohibido por la tarea).
- No se probó con `dbus-daemon` en arquitectura big endian ni con mensajes reales de MPRIS o notificaciones del escritorio.
- No se probó el fuzzing con motor nativo/`--asan` (el modo `--fuzz` de Blood 0.0.26 corre en la VM) ni con mensajes cercanos a los 4 MiB / 65 536 valores en fuzzing continuo.
- Pendiente de revisión de código por otro proveedor (regla de `AGENTS.md`).
