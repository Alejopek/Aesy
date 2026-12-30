# Informe: `linux/notify` (`aesy.notify`)

Cliente de notificaciones del escritorio (`org.freedesktop.Notifications`) en Blood sobre
`aesy.dbus`, **sin E/S** (`caps: []`). Recibe `aesy.dbus.Message`, emite `Event.Acted`,
`Event.Replied` y `Event.Closed`, y escribe llamadas en `aesy.dbus.Bus`.

## Decisiones

- **EN-2 y topes:** `clean_text` quita caracteres de control (salvo `\n`) y marcas bidi. Si el
  servidor anuncia `body-markup`, escapa `&`, `<` y `>` en el cuerpo; si no, lo envía tal cual.
  Topes: `200` caracteres en título, `2000` en cuerpo, `8` acciones y `100` caracteres por acción.
  El título y el cuerpo se recortan antes de escapar para no superar el tope de escalares de entrada.
- **Estado en vuelo y reemplazos:** hasta recibir el número (`u32`) que responde `Notify`, un
  `show` o `close` posterior con la misma `key` se guarda (`queued_show` / `queued_close`) y se
  aplica al llegar la respuesta, sin perder el último estado ni dejar una notificación huérfana. Si
  la entrada se desalojó mientras estaba en vuelo, se envía `CloseNotification` al llegar su número.
  Máximo `200` notificaciones a la vez: al desbordar se cierra la más vieja (priorizando las que no
  están en vuelo).
- **Dueños y reinicios:** `ActionInvoked`, `NotificationClosed`, `ActivationToken` y
  `NotificationReplied` solo se aceptan si `message.sender` coincide con el dueño actual de
  `org.freedesktop.Notifications` y para un número propio. `NameOwnerChanged` solo vale si viene
  de `org.freedesktop.DBus`: si el dueño viejo no estaba vacío (reinicio real o salida) olvida los
  números viejos; si estaba vacío (arranque disparado por nuestro `Notify`) conserva lo que está
  en vuelo. En ambos casos apaga capacidades y vuelve a pedir `GetCapabilities` si hay nuevo dueño.
- **Respuesta en línea y hints:** si el servidor anuncia `inline-reply` y la nota trae `reply`,
  agrega la acción `inline-reply` usando el mismo texto visible de `reply` y el hint
  `x-kde-reply-placeholder-text`. `Note.open` es `Option<str>` con el texto visible de la acción
  `default`. Envía los hints
  `desktop-entry="aesy"`, `urgency` (`2` si urgente, `1` normal), `transient`, `suppress-sound`,
  `value` (0–100) y `expire_timeout = -1`. La acción `default` se emite como `Event.Acted` con
  `action: ""`.
- **Sonda aislada:** `linux/notify/probe/` corre en `linux/notify/test.sh` contra un `dbus-daemon`
  privado con un servidor falso escrito con `aesy.dbus` en otro proceso.

## Qué se midió

- `blood --json check`: `ok: true`, `0` errores en los `16` paquetes del workspace.
- `blood test linux/notify`: `6` pruebas pasadas, `0` falladas.
- `blood test linux/notify --fuzz 60s -k 'fuzz'`: `3491` casos, `41` en corpus, `1234` aristas,
  `0` fallos.
- `./linux/notify/test.sh` (contra `dbus-daemon` privado): `server: SERVER_OK`,
  `client: CLIENT_OK` (capacidades, `Notify`, `NotificationReplied` y `CloseNotification`).

## Qué no se probó

- El servidor de notificaciones de la sesión real (prohibido en la tarea).
- Servidores que ignoren `inline-reply` o que devuelvan iconos/hints propios.
- Carga sostenida con más de `200` notificaciones en vuelo simultáneas.
