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

<img src="docs/img/aesy.png" alt="Aesy on the PC and on the phone. A liquid thread joins both devices, with the actions hanging from it, above the music, the notifications and a file on its way.">

</div>

> [!WARNING]
> **Aesy is experimental.** Nobody has audited it, and it depends on [Blood](https://github.com/anomalyco/blood), a pre-alpha
> compiler. Do not trust it with anything you cannot afford to lose or leak.

## Features

|  |  |
|---|---|
| **Notifications** | See them on the PC grouped by app, with their pictures. Reply, use their buttons or dismiss them. |
| **Files and folders** | Drag them onto the window, or share them from Android. Folders keep their structure, and the sender knows they arrived whole. |
| **Clipboard and text** | Copy on one side, paste on the other. Links open in the browser. |
| **Touchpad and keyboard** | The phone moves the pointer, with two and three finger gestures, and types in any language. |
| **Music and volume** | Control what is playing, in both directions, with its cover. |
| **Screen and cameras** | See the phone's screen and cameras on the PC, the right way up even if you turn the phone. It uses [scrcpy](https://github.com/Genymobile/scrcpy). |
| **Find my phone** | It rings even when silenced, and either side can stop it. |
| **Away from home** | If both devices are on your [Tailscale](https://tailscale.com) network, they find each other. |
| **One look** | Material You colours that follow your desktop, and the phone changes with it. English and Spanish. |

It speaks KDE Connect's protocol, version 8, with its own code: it also pairs with KDE Connect on another PC. SMS, calls,
remote commands, slides and browsing the phone's files are not there yet. [What works, and how it was checked](docs/PARIDAD.md).

<div align="center">
<img src="docs/img/telefono.png" alt="The app: home, touchpad, permissions and settings.">
</div>

## Download

Install it on both sides. Every file is on the [releases page](https://github.com/Alejopek/Aesy/releases/latest), with its checksum.

| System | |
|---|---|
| **Android 9 or later** (arm64) | `Aesy-0.1.0-arm64.apk` |
| **Arch Linux** | `yay -S aesy-bin` |
| **Debian 13, Ubuntu 24.04** or later | `sudo apt install ./aesy_0.1.0_amd64.deb` |
| **Fedora 40** or later | `sudo dnf install ./aesy-0.1.0-1.x86_64.rpm` |
| **Any other** with systemd and glibc 2.39 | `Aesy-0.1.0-x86_64.AppImage` |

You need Wayland and a graphics card with Vulkan or OpenGL. The touchpad, the keyboard and the clipboard ask the
compositor for protocols that Hyprland, Sway, niri and others have, and GNOME does not. So far it has only been used on Hyprland.

### First connection

1. On Arch, start the service: `systemctl --user enable --now aesy`. The other packages start it when you log in, and the AppImage when you open it.
2. Open Aesy on the phone and on the PC, with both on the same network.
3. Tap the other device, check that both show the **same code**, and accept on both sides.

Then turn on what you want for each device: files, clipboard, touchpad and keyboard start off. If a firewall is running,
open port 1716 for TCP and UDP. Aesy can live next to KDE Connect.

## Security and privacy

- Everything goes over TLS, straight from one device to the other. Each one remembers the other's certificate, and if it
  changes the connection is refused.
- Permissions are set per device and per feature. What gives control over the PC starts off.
- The service runs without root, inside a systemd sandbox that only lets it write to its own folder and to Downloads.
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
