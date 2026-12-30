# Plan

## Objetivo

1. Una alternativa a KDE Connect que funcione entre una PC con Arch y Hyprland y un Android arm64.
2. Un registro honesto de dónde Blood sirvió y dónde no ([BLOOD.md](BLOOD.md)).

## Entorno comprobado (29/12/2026)

| | |
|---|---|
| PC | Arch, Hyprland 0.57.1, Iris Xe con Vulkan 1.4, 1920x1080 a 60 Hz |
| Teléfono | Redmi Note 13 Pro 5G, arm64-v8a, Android 16 (API 36), HyperOS 3 |
| Compilador | Blood 0.0.26, Clang 23, OpenSSL 3.6 |
| Android | NDK 27.1.12297006, SDK 37.0, JDK 17, Blood Native 0.2.2 sobre Expo 58 |
| Referencia | KDE Connect 26.08.3 en la PC, 1.37.8 en el teléfono |

## Arquitectura

```
core/            Blood puro, sin E/S: paquetes, estados, emparejamiento, permisos, plugins
daemon/          Blood, Linux: red, plugins, IPC
desktop/         Blood + pkg/ui
cli/             Blood: controla el daemon
linux/           Blood: D-Bus, avisos, MPRIS y volumen
model/           Blood: el estado y los textos que comparten las dos interfaces
theme/           Blood: paletas, contraste y colores de Caelestia
mobile/          Blood Native (Expo)
mobile/modules/  Kotlin mínimo
native/          Shims en C
```

`core/` recibe eventos (bytes, reloj, decisiones de la persona) y devuelve acciones (enviar, guardar,
avisar, cortar). No abre sockets ni archivos ni lee la hora. Por eso se prueba con `verify.simulate`, y el
mismo código corre en el daemon y en Android.

## Fase 0: ¿se puede?

Un día de trabajo de agentes por prueba. El código vive en `spikes/` y **se descarta** al terminar, salvo
los shims.

| Prueba | Pasa si | Evidencia |
|---|---|---|
| **A. TLS mutuo** | Blood con el shim se empareja con KDE Connect en Android e intercambia un ping | Registro de la sesión y ping visible en el teléfono |
| **B. Interfaz** | Ventana y panel layer-shell leen los colores de Caelestia, animan fluido y dan 0 cuadros ocultos | Capturas y contador de cuadros |
| **C. Android** | App Blood Native con servicio en Kotlin y `core` como `cdylib` mantiene la conexión 30 min con la pantalla apagada y sin cable | Registro de latidos en la PC |

**Al terminar se para** y se muestran los resultados.

## Etapa 1: primera versión

De punta a punta, una función por vez. El orden reduce riesgo: primero lo que todo lo demás necesita.

1. `core/`: paquetes, saludo, emparejamiento y permisos, con las cuatro pruebas de CVE.
2. Daemon: descubrimiento, conexión por IP, reconexión, IPC y CLI.
3. Batería, ping y encontrar teléfono.
4. Archivos, texto y enlaces.
5. Portapapeles.
6. Notificaciones.
7. Entrada remota.
8. Multimedia y volumen.

La interfaz de cada función se hace junto con ella. **Se para al terminar.**

| Pieza | Escribió | Revisó |
|---|---|---|
| `core/`, `daemon/`, `cli/` | Claude | Antigravity, y Codex la segunda vuelta ([daemon](revisiones/daemon.md)) |
| `native/tls` | Codex | Claude y Antigravity |
| `native/wayland`, `native/drop` | Codex | Claude |
| `linux/` (D-Bus, avisos, MPRIS, volumen) | Antigravity | Claude |
| `desktop/`, `model/` | Claude | Codex ([ventana](revisiones/ventana.md)) |
| Paletas oficiales y su prueba de contraste | Antigravity | Claude |
| `mobile/modules` (Kotlin) | Antigravity y Codex | Claude |
| Touchpad, `mobile/src` | Claude, sobre una base de Codex | Codex ([app](revisiones/app.md)) |

## Etapa 2

SFTP, presentaciones, comandos, scrcpy, SMS y llamadas, señal, bloqueo y teclado de la PC en el teléfono.

## Extras

Reanudar transferencias, historial de portapapeles, webcam, reglas automáticas, buscador de acciones y
widget de Caelestia. Solo con lo anterior estable.

## Terminado significa

Funciona entre la PC y el teléfono reales, tiene pruebas que pasan, lo revisó un modelo de otro proveedor y
figura en [PARIDAD.md](PARIDAD.md). Lo que no se pudo probar se dice.

## Riesgos

| Riesgo | Qué hacemos |
|---|---|
| Blood rompe compatibilidad casi a diario | Versión fijada; se actualiza en una tarea aparte |
| El verificador acepta programas inseguros | ASan y UBSan, fuzzing y claves fuera de la memoria de Blood |
| HyperOS mata servicios en segundo plano | La prueba C lo mide antes de construir |
| Layer-shell es público en Blood desde hace un día | La prueba B lo ejercita en Hyprland |
| KDE Connect oficial ocupa el puerto 1716 | Se pausa durante las pruebas |
