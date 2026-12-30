# Aesy

Tu teléfono Android y tu PC con Linux conectados: notificaciones, archivos, portapapeles, control
remoto y pantalla. Habla el protocolo 8 de KDE Connect y está escrito en
[Blood](https://github.com/anomalyco/blood).

> **Experimental. No lo uses para datos que te importen.**
> Aesy no fue auditado y depende de Blood, un compilador pre-alpha que rompe compatibilidad entre
> versiones y cuyo verificador de ownership todavía acepta algunos programas inseguros.

Estado: primera versión en uso con un Redmi Note 13 Pro 5G. **Falta terminar de medirla y revisarla**, así que todavía no
la des por buena. Qué anda y con qué evidencia: [paridad](docs/PARIDAD.md).

## Qué hace

Entre una PC con Linux y Wayland y un Android 9 o posterior: batería, ping, encontrar el teléfono, archivos y
carpetas, texto y enlaces, portapapeles, notificaciones con respuesta, mouse y teclado, música y volumen. Con scrcpy, la
pantalla y las cámaras del teléfono; con Tailscale, también fuera de casa. También
habla con KDE Connect, de los dos lados.

Mouse, teclado, archivos y portapapeles empiezan apagados para cada equipo nuevo.

No hay servidores de Aesy ni telemetría. Lo único que sale a internet es la carátula de lo que suena, cuando el
reproductor da una dirección en vez de un archivo: la baja el teléfono, y se apaga en Ajustes.

## Compilar

Hace falta Blood 0.0.26, OpenSSL 3, Clang 22 y Rust, para compilar wgpu-native. Para el teléfono, además, el SDK y el NDK de Android y Node.

```sh
export PATH="$HOME/.blood/toolchains/v0.0.26:$PATH" BLOOD_CC=/usr/lib/llvm22/bin/clang
blood build daemon -o build/aesyd
blood build cli -o build/aesy
native/wgpu/instalar.sh                                         # una vez: deja wgpu-native en ~/.local
BLOOD_CC=~/.local/wgpu-native/bin/wgpu-clang blood build desktop -o build/aesy-ventana
mobile/release.sh                                               # APK para arm64
```

`./instalar.sh` copia los tres programas a `~/.local` y enciende el servicio de usuario, sin root.
`./instalar.sh --quitar` lo deshace. Aesy y KDE Connect usan el mismo puerto: con los dos prendidos, Aesy toma el
siguiente libre.

## Probar

```sh
blood test core                              # y model, theme, daemon, desktop
pruebas/red.sh pruebas/hostil.sh             # también archivos.sh, oficial.sh y resistencia.sh
pruebas/red.sh pruebas/escritorio.sh && pruebas/servicio.sh && pruebas/instalador.sh
pruebas/otro-usuario.sh                      # otra cuenta de la misma PC; usa los UIDs de /etc/subuid
pruebas/red.sh pruebas/velocidad.sh          # contra iperf3
(cd mobile && bash compartir.sh && npx blood-native test)
```

Las pruebas de red corren en una red virtual, sin root y sin tocar la tuya.

## Más

- [Plan](docs/PLAN.md)
- [Modelo de amenazas](docs/AMENAZAS.md)
- [Decisiones](docs/DECISIONES.md)
- [Código que no es Blood, y por qué](docs/FRONTERAS.md)
- [Paridad con KDE Connect](docs/PARIDAD.md)
- [Cómo le fue a Blood](docs/BLOOD.md)

## Licencia

[GPL-3.0-or-later](LICENSE).
