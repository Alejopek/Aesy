<div align="center">

<img src="desktop/recursos/aesy.svg" width="112" alt="">

# Aesy

**Your phone and your PC, connected.**

Notifications, files, clipboard, music and a touchpad between Android and Linux,<br>directly over your own network. No accounts, no servers.

[![Release](https://img.shields.io/github/v/release/Alejopek/Aesy?color=3b5b96)](https://github.com/Alejopek/Aesy/releases/latest)
[![License](https://img.shields.io/badge/license-GPL--3.0--or--later-3b5b96)](LICENSE)
![Platforms](https://img.shields.io/badge/Linux%20(Wayland)%20%C2%B7%20Android%209%2B-3b5b96)
[![Written in Blood](https://img.shields.io/badge/written%20in-Blood-9c2f3f)](https://github.com/anomalyco/blood)

[Download](#download) · [Features](#features) · [Security](#security-and-privacy) · [How it is built](#how-it-is-built) · [Español](README.es.md)

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/img/aesy-dark.webp">
  <img src="docs/img/aesy-light.webp" alt="Aesy on the PC and on the phone. A liquid thread joins both devices, with the actions hanging from it, above the music, the notifications and a file on its way.">
</picture>

</div>

> [!WARNING]
> **Aesy is experimental.** Nobody has audited it, and it depends on [Blood](https://github.com/anomalyco/blood), a pre-alpha
> compiler. Do not trust it with anything you cannot afford to lose or leak.

## Features

|  |  |
|---|---|
| **Notifications** | See them on the PC grouped by app, with their pictures. Reply, use their buttons or dismiss them. |
| **Files and folders** | Drag them onto the window, or share them from Android. Between two Aesy, folders keep their structure and the sender knows what arrived whole. On both you choose the folder they land in. |
| **Shared folders** | From one device, look through the folders you chose to share on the other, download files or whole folders and leave others there. Nothing gets deleted or overwritten. |
| **Clipboard and text** | Copy on one side, paste on the other, and see the last things you copied on the PC from either one. Links open in the browser. |
| **Touchpad and keyboard** | The phone moves the pointer, with two and three finger gestures, and types in any language. |
| **Music and volume** | Control what is playing, in both directions, with its cover. |
| **Screen and cameras** | See the phone's screen and, from Android 12, its cameras on the PC. On Hyprland the picture turns with the phone. It uses [scrcpy](https://github.com/Genymobile/scrcpy) 2.2 or later over Android's debugging: by cable, or over Wi-Fi from Android 11, paired once with a code. |
| **Find my phone** | It rings even when silenced, and either side can stop it. |
| **Away from home** | If both devices use the same [Tailscale](https://tailscale.com) account, they find each other. |
| **AI agents** | `aesy mcp` lets an assistant ask about your phone, read-only. [How to turn it on](#ai-agents). |
| **One look** | Material You colours that follow your desktop, and the phone changes with it. Arrange the cards your way, and choose from eight icons. English and Spanish. |

It speaks KDE Connect's protocol, version 8, with its own code: it also pairs with KDE Connect on another PC. SMS, calls,
remote commands and slides are not there yet. [What works, and how it was checked](docs/PARIDAD.md).

<div align="center">
<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/img/phone-dark.webp">
  <img src="docs/img/phone-light.webp" alt="The app: home, the shared folders of the PC with one drawing per kind of file, and what was copied on it as paper notes.">
</picture>
</div>

## Download

Install it on both sides. Every file is on the [releases page](https://github.com/Alejopek/Aesy/releases/latest), with its checksum.

| System | |
|---|---|
| **Android 9 or later** (arm64) | `Aesy-0.3.0-arm64.apk` |
| **Arch Linux** | `yay -S aesy-bin` |
| **Debian 13, Ubuntu 24.04** or later | `sudo apt install ./aesy_0.3.0_amd64.deb` |
| **Fedora 40** or later | `sudo dnf install ./aesy-0.3.0-1.x86_64.rpm` |
| **Any other** with systemd, glibc 2.39 and OpenSSL 3 | `Aesy-0.3.0-x86_64.AppImage` |
| **Just the binaries**, for any folder | `aesy-0.3.0-linux-x86_64.tar.gz` |

You need Wayland and a graphics card with Vulkan or OpenGL. The touchpad, the keyboard and the clipboard ask the
compositor for protocols that Hyprland, Sway, niri and others have, and GNOME does not. So far it has only been used on Hyprland.

### First connection

1. On Arch, start the service: `systemctl --user enable --now aesy`. The other packages start it when you log in, and the
   AppImage when you open it. With just the binaries, leave `usr/bin/aesyd` running: that way it has no sandbox.
2. Open Aesy on the phone and on the PC, with both on the same network.
3. Tap the other device, check that both show the **same code**, and accept on both sides.

On the phone, give Aesy access to notifications from its Settings. Android 13 and later grey it out for apps installed from a
file: tap it anyway, then open Aesy's App info, and in the **⋮** menu choose *Allow restricted settings*.

Then turn on what you want for each device: files, shared folders, clipboard, touchpad and keyboard start off. If a firewall is running on the
PC, open UDP 1716 and TCP 1716 to 1764. Aesy can live next to KDE Connect.

## AI agents

`aesy mcp` is an [MCP](https://modelcontextprotocol.io) server. In Claude Code, add it with `claude mcp add aesy -- aesy mcp`;
in other clients, the command is `aesy` and the argument `mcp`.

It starts **off**: turn it on in Aesy → Settings → AI agent, with notifications as a separate switch. Once on, it shares your
devices' name, type, connection and battery, what is playing and the transfers in progress; with notifications, also each one's
app, title and text. All of that goes to the agent's provider. It cannot read the clipboard, send, reply or delete anything.

## Security and privacy

- What you send goes over TLS, straight from one device to the other. Each one remembers the other's certificate, and if it
  changes the connection is refused. Only the greeting that lets them find each other, with the device's name, is in the clear.
- Permissions are set per device and per feature. Files, shared folders, clipboard, touchpad and keyboard start off.
- The service runs without root, inside a systemd sandbox: in your home it can only write to its own folder, to the one where files arrive and to the ones you share.
- No telemetry. Two things use the internet, and you can see both in Settings: covers that a player only gives as a web
  address, and **Check for updates**, only when you tap it.

The [threat model](docs/AMENAZAS.md) lists what it protects against and what it does not. Found a hole? See [SECURITY.md](SECURITY.md).

## How it is built

Aesy started as a question: is [Blood](https://github.com/anomalyco/blood), a very young language, good enough for a real
application? Two thirds of the code is Blood: the protocol, the service, the window and the app's interface. The rest is
Kotlin, where Android demands its own classes, and a little C for TLS and Wayland.

```
core/      the protocol and the rules, with no input or output: the same code runs on the PC and on the phone
daemon/    the service           desktop/  the window          cli/  the command line
mobile/    the Android app       linux/    D-Bus, MPRIS, PulseAudio and notifications, in pure Blood
native/    the C that could not be avoided
```

The service uses about 12 MB of memory and no CPU while idle. Hidden, the window draws nothing. The honest account of what
went well, what hurt and which compiler bugs turned up is in [docs/BLOOD.md](docs/BLOOD.md).

## Contributing

[CONTRIBUTING.md](CONTRIBUTING.md) explains how to build it and run the tests. The rest of the documentation is in Spanish:
[decisions](docs/DECISIONES.md), [code that is not Blood, and why](docs/FRONTERAS.md), [parity with KDE Connect](docs/PARIDAD.md)
and [plan](docs/PLAN.md).

## License

[GPL-3.0-or-later](LICENSE). Aesy is not affiliated with KDE. It includes the [Rubik](https://github.com/googlefonts/rubik) typeface (OFL)
and [wgpu-native](https://github.com/gfx-rs/wgpu-native) (MIT or Apache-2.0).
