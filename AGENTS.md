# Reglas para agentes

Leé `docs/PLAN.md`, `docs/AMENAZAS.md` y `docs/DECISIONES.md` antes de tocar código.

## Blood

Ningún modelo conoce bien este lenguaje. **No inventes sintaxis ni APIs.**

1. Usá la versión fijada: `export PATH="$HOME/.blood/toolchains/v0.0.26:$PATH"`.
2. Antes de escribir: `blood guide`, y `blood guide list` para el tema que toque.
3. Buscá firmas reales: `blood map --sig '<patrón>'`, `blood show --docs <símbolo>`.
4. Escribí de a poco y corré `blood --json check` después de cada paso.
5. ¿Bug del compilador? Caso mínimo en `blood-bugs/`, anotá la solución temporal y seguí. No abras issues.
6. Claves que vienen de la red: `std.SecureMap`, nunca `std.Map` ni `std.Set`.
7. Nunca `std.crypto`, `pkg/crypto` ni `pkg/tls` para datos reales.

## Seguridad

- Las reglas de `docs/AMENAZAS.md` tienen identificador (ID-1, NA-2…). Nombrá en la prueba la que cubre.
- Todo lo que llega de la red tiene límite de tamaño, profundidad, cantidad y tiempo.
- No registres contenido de notificaciones, mensajes, portapapeles ni claves.
- No copies código de KDE Connect. Mirá su comportamiento y escribilo de nuevo.

## Trabajo

- Un worktree y una rama por tarea. Tocá solo los archivos que tu tarea permite.
- Commits convencionales, en español, sin atribución a IA ni `Co-Authored-By`.
- Nunca hagas `push`, publiques, uses `sudo`, instales paquetes ni toques la configuración de Hyprland,
  Caelestia o el teléfono.
- No desactives ni debilites una prueba para que pase.
- Quien escribe no aprueba su trabajo. Red, TLS, permisos, comandos y archivos los revisa otro proveedor.
- Si algo falla tres veces por la misma causa, pará y avisá.
- Informá lo que mediste y lo que no pudiste probar. Un resultado malo pero real sirve; uno inventado, no.

## Comentarios

Solo el porqué que el código no puede mostrar. Un atajo con un límite conocido lleva
`shortcut: <límite>, <cuándo cambiarlo>`.
