# Contributing

*[En español, más abajo.](#colaborar)*

Issues and pull requests are welcome, in English or Spanish. Before a large change, open an issue: some limits are there on
purpose and are written down in [docs/DECISIONES.md](docs/DECISIONES.md).

## Build

You need Blood 0.0.26, Clang 22, Rust (it builds the graphics library), and the headers of OpenSSL 3, Wayland,
xkbcommon, XCB, fontconfig, FreeType and HarfBuzz. Clang 23.1 miscompiles some loops.

```sh
export PATH="$HOME/.blood/toolchains/v0.0.26:$PATH" BLOOD_CC=/usr/lib/llvm22/bin/clang
blood build daemon -o build/aesyd
blood build cli -o build/aesy
native/wgpu/instalar.sh          # once: leaves wgpu-native in ~/.local/wgpu-native
BLOOD_CC=~/.local/wgpu-native/bin/wgpu-clang blood build desktop -o build/aesy-ventana
./instalar.sh                    # copies them to ~/.local and enables the service, without root. --quitar undoes it
```

The app also needs Node, JDK 17, `rg` and the Android SDK with platform 37, Build Tools 37.0.0 and NDK 27.1.12297006:
`(cd mobile && npm ci)` and then `mobile/release.sh`.

The packages are made inside a throwaway Ubuntu 24.04 container: `paquetes/ubuntu.sh`, `paquetes/compilar.sh` and
`paquetes/armar.sh`, in that order.

## Test

```sh
blood test core                              # and model, theme, sound, daemon, desktop, cli, linux/dbus…
(cd mobile && bash compartir.sh && npx blood-native test)
mobile/modules/aesy/test.sh                  # the Kotlin side, against a real server
native/tls/test.sh                           # and drop, wayland: the C, with sanitizers
pruebas/red.sh pruebas/hostil.sh             # and archivos, escritorio, convivir, tailscale, dos-caminos, oficial, velocidad
pruebas/mcp.sh && pruebas/servicio.sh && pruebas/instalador.sh && pruebas/otro-usuario.sh
```

The network tests run in a virtual network, without root and without touching yours.

Before a release, run them again on what is going to be shipped, not on your own build: it is compiled somewhere else and does
not behave the same. `AESY_BIN=path/to/usr/bin pruebas/red.sh pruebas/dos-caminos.sh`, and the rest.

## Rules

- [docs/AMENAZAS.md](docs/AMENAZAS.md) gives each security rule an identifier. The test that covers it names it.
- Everything that comes from the network has a limit on size, depth, amount and time.
- No code copied from KDE Connect: look at what it does and write it again.
- No new dependency or non-Blood code without a line in [docs/FRONTERAS.md](docs/FRONTERAS.md) saying why.
- [Conventional commits](https://www.conventionalcommits.org), in Spanish like the rest of the history.

---

# Colaborar

Los avisos de fallas y los cambios son bienvenidos, en español o en inglés. Antes de un cambio grande, abrí un issue: algunos
límites son a propósito y están en [docs/DECISIONES.md](docs/DECISIONES.md). Cómo compilar, probar y qué reglas seguir está
arriba; los comandos son los mismos. Los comentarios, los commits y la documentación técnica van en español.
