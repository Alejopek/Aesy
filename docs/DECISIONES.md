# Decisiones

La más nueva arriba.

## 2026-12-29 · Licencia propuesta: GPL-3.0-or-later (**falta que la apruebe Ale**)

KDE Connect es `GPL-2.0-only OR GPL-3.0-only`. Aesy se escribe mirando su comportamiento, sin copiar
código, pero GPLv3 deja la puerta abierta a hacerlo alguna vez. Es compatible con OpenSSL 3 (Apache-2.0),
Blood (MIT), Blood Native (MIT) y wgpu-native (MIT/Apache-2.0). `scrcpy`, `adb` y `sshfs` se ejecutan
aparte. Alternativa: MIT, más permisiva, que cierra esa puerta. No hay archivo `LICENSE` hasta decidirlo.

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
