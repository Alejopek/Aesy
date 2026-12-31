<div align="center">

<img src="desktop/recursos/aesy.svg" width="112" alt="">

# Aesy

**Tu teléfono y tu PC, conectados.**

Notificaciones, archivos, portapapeles, música y un touchpad entre Android y Linux,<br>directo por tu propia red. Sin cuentas y sin servidores.

[![Versión](https://img.shields.io/github/v/release/Alejopek/Aesy?color=3b5b96&label=versi%C3%B3n)](https://github.com/Alejopek/Aesy/releases/latest)
[![Licencia](https://img.shields.io/badge/licencia-GPL--3.0--or--later-3b5b96)](LICENSE)
![Plataformas](https://img.shields.io/badge/Linux%20(Wayland)%20%C2%B7%20Android%209%2B-3b5b96)
[![Escrito en Blood](https://img.shields.io/badge/escrito%20en-Blood-9c2f3f)](https://github.com/anomalyco/blood)

[Descargar](#descargar) · [Qué hace](#qué-hace) · [Seguridad](#seguridad-y-privacidad) · [Cómo está hecho](#cómo-está-hecho) · [English](README.md)

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/img/aesy-dark.webp">
  <img src="docs/img/aesy-light.webp" alt="Aesy en la PC y en el teléfono. Un hilo líquido une los dos equipos, con las acciones colgando, arriba de la música, las notificaciones y un archivo en camino.">
</picture>

</div>

> [!WARNING]
> **Aesy es experimental.** Nadie la auditó y depende de [Blood](https://github.com/anomalyco/blood), un compilador pre-alpha.
> No le confíes nada que no puedas perder o que no deba filtrarse.

## Qué hace

|  |  |
|---|---|
| **Notificaciones** | Las ves en la PC, agrupadas por app y con sus imágenes. Respondé, usá sus botones o descartalas. |
| **Archivos y carpetas** | Arrastralos a la ventana o compartilos desde Android. Entre dos Aesy, las carpetas conservan su estructura y quien manda sabe qué llegó entero. En los dos elegís en qué carpeta se guarda. |
| **Carpetas compartidas** | Mirá desde un equipo las carpetas que elegiste compartir en el otro, bajá archivos o carpetas enteras y dejá otros ahí. No se borra ni se pisa nada. |
| **Portapapeles y texto** | Copiás de un lado y pegás del otro, y desde los dos ves lo último que copiaste en la PC. Los enlaces se abren en el navegador. |
| **Touchpad y teclado** | El teléfono mueve el puntero, con gestos de dos y tres dedos, y escribe en cualquier idioma. |
| **Música y volumen** | Manejás lo que suena, en los dos sentidos y con su carátula. |
| **Pantalla y cámaras** | Ves la pantalla del teléfono en la PC y, desde Android 12, también sus cámaras. En Hyprland la imagen gira con el teléfono. Usa [scrcpy](https://github.com/Genymobile/scrcpy) 2.2 o más nuevo, con la depuración de Android: por cable, o por Wi-Fi desde Android 11, que se vincula una vez con un código. |
| **Encontrar el teléfono** | Suena aunque esté en silencio, y cualquiera de los dos lados lo calla. |
| **Fuera de casa** | Si los dos equipos usan la misma cuenta de [Tailscale](https://tailscale.com), se encuentran solos. |
| **Agentes de IA** | `aesy mcp` deja que un asistente pregunte por el teléfono, solo para leer. [Cómo se enciende](#agentes-de-ia). |
| **Una sola cara** | Colores Material You que siguen a tu escritorio, y el teléfono cambia con él. Las tarjetas se acomodan como quieras y hay ocho íconos para elegir. En español y en inglés. |

Habla el protocolo 8 de KDE Connect con código propio: también se empareja con el KDE Connect de otra PC. Todavía faltan SMS,
llamadas, comandos remotos y diapositivas. [Qué anda y cómo se comprobó](docs/PARIDAD.md).

<div align="center">
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/img/phone-dark.webp">
  <img src="docs/img/phone-light.webp" alt="La app: el inicio, las carpetas compartidas de la PC con un dibujo por tipo de archivo, y lo copiado en ella como papelitos.">
</picture>
</div>

## Descargar

Se instala en los dos lados. Todo está en la [página de versiones](https://github.com/Alejopek/Aesy/releases/latest), con su suma de control.

| Sistema | |
|---|---|
| **Android 9 o posterior** (arm64) | `Aesy-0.3.0-arm64.apk` |
| **Arch Linux** | `yay -S aesy-bin` |
| **Debian 13, Ubuntu 24.04** o posterior | `sudo apt install ./aesy_0.3.0_amd64.deb` |
| **Fedora 40** o posterior | `sudo dnf install ./aesy-0.3.0-1.x86_64.rpm` |
| **Cualquier otro** con systemd, glibc 2.39 y OpenSSL 3 | `Aesy-0.3.0-x86_64.AppImage` |
| **Solo los binarios**, para cualquier carpeta | `aesy-0.3.0-linux-x86_64.tar.gz` |

Hace falta Wayland y una placa con Vulkan u OpenGL. El touchpad, el teclado y el portapapeles le piden al compositor
protocolos que tienen Hyprland, Sway, niri y otros, y GNOME no. Por ahora solo se usó en Hyprland.

### La primera conexión

1. En Arch, encendé el servicio: `systemctl --user enable --now aesy`. Los otros paquetes lo encienden al entrar en la
   sesión, y la AppImage al abrirla. Con los binarios solos, dejá corriendo `usr/bin/aesyd`: así va sin encierro.
2. Abrí Aesy en el teléfono y en la PC, los dos en la misma red.
3. Tocá el otro equipo, fijate que los dos muestren el **mismo código** y aceptá de los dos lados.

En el teléfono, dale a Aesy el acceso a notificaciones desde sus Ajustes. Desde Android 13 sale gris para lo que se instala desde
un archivo: tocalo igual, abrí la información de la app y, en el menú **⋮**, permití los ajustes restringidos.

Después encendé lo que quieras para cada equipo: archivos, carpetas compartidas, portapapeles, touchpad y teclado empiezan apagados. Si tenés un
firewall en la PC, abrí UDP 1716 y TCP 1716 a 1764. Aesy puede convivir con KDE Connect.

## Agentes de IA

`aesy mcp` es un servidor [MCP](https://modelcontextprotocol.io). En Claude Code se agrega con `claude mcp add aesy -- aesy mcp`;
en otros clientes, el programa es `aesy` y el argumento `mcp`.

Viene **apagado**: se enciende en Aesy → Ajustes → Agente de IA, y los avisos aparte. Encendido, comparte el nombre, tipo,
conexión y batería de tus equipos, lo que suena y las transferencias en curso; con los avisos, también la app, el título y el
texto de cada uno. Todo eso se va al proveedor del agente. No puede leer el portapapeles, mandar, contestar ni borrar nada.

## Seguridad y privacidad

- Lo que mandás va por TLS, directo de un equipo al otro. Cada uno recuerda el certificado del otro, y si cambia se corta la
  conexión. Solo el saludo con el que se encuentran, que lleva el nombre del equipo, va sin cifrar.
- Los permisos son por equipo y por función. Archivos, carpetas compartidas, portapapeles, touchpad y teclado empiezan apagados.
- El servicio corre sin root, encerrado por systemd: de tu carpeta personal solo puede escribir en la suya, en la que elegiste para lo que llega y en las que compartís.
- Sin telemetría. Hay dos cosas que usan internet, y las dos se ven en Ajustes: las carátulas que un reproductor solo da
  como dirección web, y **Buscar actualización**, solo cuando lo tocás.

El [modelo de amenazas](docs/AMENAZAS.md) dice de qué protege y de qué no. ¿Encontraste un agujero? Mirá [SECURITY.md](SECURITY.md).

## Cómo está hecho

Aesy empezó como una pregunta: ¿alcanza [Blood](https://github.com/anomalyco/blood), un lenguaje muy joven, para una
aplicación de verdad? Dos tercios del código son Blood: el protocolo, el servicio, la ventana y la interfaz de la app. El
resto es Kotlin, donde Android exige sus propias clases, y un poco de C para TLS y Wayland.

```
core/      el protocolo y las reglas, sin entrada ni salida: el mismo código corre en la PC y en el teléfono
daemon/    el servicio           desktop/  la ventana          cli/  la línea de comandos
mobile/    la app de Android     linux/    D-Bus, MPRIS, PulseAudio y avisos, en Blood puro
native/    el C que no se pudo evitar
```

El servicio usa unos 12 MB de memoria y nada de CPU en reposo. Escondida, la ventana no dibuja nada. El registro honesto de
qué salió bien, qué costó y qué fallas del compilador aparecieron está en [docs/BLOOD.md](docs/BLOOD.md).

## Colaborar

[CONTRIBUTING.md](CONTRIBUTING.md) explica cómo compilarla y correr las pruebas. Además: [decisiones](docs/DECISIONES.md),
[código que no es Blood, y por qué](docs/FRONTERAS.md), [paridad con KDE Connect](docs/PARIDAD.md) y [plan](docs/PLAN.md).

## Licencia

[GPL-3.0-or-later](LICENSE). Aesy no tiene relación con KDE. Incluye la letra [Rubik](https://github.com/googlefonts/rubik) (OFL) y
[wgpu-native](https://github.com/gfx-rs/wgpu-native) (MIT o Apache-2.0).
