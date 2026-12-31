# Changelog

## 0.3.0 · sin publicar

Changes for the PC. *Cambios para la PC.*

- Move the cards by dragging them by their name: above, below or beside any other, with as many columns as fit. Clicking the name
  shows buttons that do the same. The order is remembered, and the cards now use the whole window. *Mover las tarjetas arrastrándolas
  del nombre: arriba, abajo o al lado de cualquier otra, con las columnas que entren. Al tocar el nombre aparecen botones para lo
  mismo. El orden se recuerda, y las tarjetas ahora usan toda la ventana.*
- `aesy mcp`: an AI agent can ask about your devices. It can only look, it starts off, and reading notifications is a separate switch in
  Settings. *Un agente de IA puede preguntar por tus equipos. Solo mira, viene apagado, y leer los avisos se enciende aparte en
  Ajustes.*
- The window uses about 25 MB less memory and opens faster on PCs with several graphics drivers installed. *La ventana usa unos 25 MB
  menos y abre más rápido en PCs con controladores gráficos de varias marcas.*
- `aesy` finds the service even when it is started without the session's variables. *`aesy` encuentra el servicio aunque lo abran sin
  las variables de la sesión.*

## 0.2.0 · 2026-12-30

- Clipboard history of the PC, in the window and on the phone: the last 30 texts of the day, kept only in memory. Android does not
  let any app read the phone's own history. *Historial del portapapeles de la PC, en la ventana y en el teléfono: los últimos 30
  textos del día, solo en memoria. Android no deja leer el del teléfono.*
- Choose the folder where received files are saved, on the PC and on the phone. *Elegir en qué carpeta se guarda lo que llega, en
  la PC y en el teléfono.*
- A new icon, and eight to choose from in Settings, on the PC and on the phone. *Ícono nuevo, y ocho para elegir en Ajustes, en la
  PC y en el teléfono.*
- Glass is more transparent, and stays readable with every palette. *El vidrio es más transparente, y se lee con todas las
  paletas.*

After updating the phone app, the shortcut on the home screen may have to be added again. *Al actualizar la app, quizás haya que
volver a poner el acceso directo en la pantalla de inicio.*

## 0.1.1 · 2026-12-30

Two network fixes in the PC program. The phone app is the same. *Dos arreglos de red en el programa de la PC. La app del
teléfono es la misma.*

- With the 0.1.0 packages on OpenSSL 3.2 or later, two PCs paired but could not send files or connect again. Files did not
  reach KDE Connect on another PC either. *Con los paquetes de la 0.1.0, dos PCs se emparejaban pero no podían mandarse archivos
  ni volver a unirse. Al KDE Connect de otra PC tampoco le llegaban.*
- With Tailscale on both and another paired device missing, the connection moved between the two networks every 30 seconds. Now it
  stays on the local one. *Con Tailscale y otro equipo emparejado ausente, la conexión saltaba de una red a otra.*

Known limit: if Aesy and KDE Connect on another PC call each other at the same moment the first time, both connections close.
Search again and they meet. *Límite conocido: si Aesy y el KDE Connect de otra PC se llaman a la vez la primera vez, se cortan las
dos conexiones. Buscando de nuevo se encuentran.*

## 0.1.0 · 2026-12-30

First version. *Primera versión.*

- Pairing with a code that both sides compare, certificates pinned per device, and permissions per device and feature.
- Notifications with pictures, replies and buttons; files and whole folders; clipboard, text and links; touchpad and keyboard;
  music and volume in both directions; ping and find my phone, even silenced.
- The phone's screen and cameras through scrcpy, with the camera turning with the phone on Hyprland.
- Finds the other device on the local network, by address, and through your Tailscale account.
- Shared Material You colours, English and Spanish, reduced motion and a low-power mode.
- Packages for Arch, Debian, Ubuntu and Fedora, an AppImage and an APK for arm64.

Known limits: only tried on Hyprland with one phone (Redmi Note 13 Pro 5G, Android 16). On GNOME the touchpad, the keyboard and
the clipboard do not work. The PC window has no screen reader support, because `pkg/ui` does not offer it on Linux yet.
