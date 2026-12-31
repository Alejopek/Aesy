# Changelog

## Unreleased · Sin publicar

- See the folders the other device shares, on the phone and on the PC: download files from them and leave others there. Each device
  shows only the folders chosen on it, up to eight, and only to the devices you allow. Nothing can be deleted, renamed or overwritten,
  and hidden files are never shown. Both sides need this version. *Ver las carpetas que comparte el otro equipo, en el teléfono y en la
  PC: bajar archivos y dejar otros ahí. Cada equipo muestra solo las carpetas que se eligieron en él, hasta ocho, y solo a los equipos
  que dejes. No se puede borrar, renombrar ni pisar nada, y lo oculto no se muestra. Hace falta esta versión en los dos.*
- Download several files or whole folders at once. On the PC: click to select, double click to open, press and hold or drag a frame to
  pick many, sort by name, date, size or type, and see them as a list, as a grid or in a large panel. *Bajar varios archivos o carpetas
  enteras de una vez. En la PC: un clic marca, dos abren, y manteniendo apretado o arrastrando un marco se marcan muchos; se ordenan por
  nombre, fecha, tamaño o tipo, y se ven en lista, en cuadrícula o en un panel grande.*
- On the phone, the shared folders and what was copied on the PC have a look of their own: folders and files drawn by kind, press and
  hold to pick several, and each copied thing as a note that says what it is: a link, a colour, a number or a text. *En el teléfono,
  las carpetas compartidas y lo copiado en la PC tienen cara propia: carpetas y archivos dibujados según lo que son, mantener apretado
  para marcar varios, y cada cosa copiada como un papelito que dice qué es: un enlace, un color, un número o un texto.*
- Many files in a row are one single notice, sound and vibration, and they can all be stopped at once. *Muchos archivos seguidos son un
  solo aviso, sonido y vibración, y se pueden parar todos juntos.*
- With the see-through window, the background is now the clearest part and the sidebar stands out from it. *Con la ventana de vidrio,
  ahora el fondo es lo más transparente y la barra se distingue de él.*
- Fixed: on some phones Aesy's sounds followed the ringtone volume and could be heard with the media volume at zero. *Arreglado: en
  algunos teléfonos los sonidos de Aesy seguían el volumen del timbre y se oían con el multimedia en cero.*
- Fixed: on the phone, holding a button of the home screen left a spike where the thread meets the devices. *Arreglado: en el teléfono,
  al mantener apretado un botón del inicio quedaba una púa donde el hilo se une a los equipos.*
- Fixed: closing a song's cover flashed the whole picture for an instant. *Arreglado: al cerrar la carátula, la foto entera aparecía
  un instante.*
- The phone's screen and cameras also work without a cable, over Android's wireless debugging (Android 11 or later). The first time you
  pair it from the window, with the six digits the phone shows. *La pantalla y las cámaras del teléfono también andan sin cable, con la
  depuración inalámbrica de Android (11 o más nuevo). La primera vez se vincula desde la ventana, con los seis números que muestra el
  teléfono.*
- Fixed: after tapping Reply on a notification, what you typed was lost until you clicked the field (since 0.3.0). *Arreglado: al tocar
  Responder en un aviso, lo que escribías se perdía hasta hacer clic en el campo (desde la 0.3.0).*
- Unpairing a device also turns off its phone screen permission, and turning that off always stops a screen that was about to open.
  *Desemparejar un equipo también le apaga el permiso de pantalla, y apagarlo frena siempre la que estaba por abrirse.*
- In a narrow window the buttons for the screen and the cameras no longer get cut off. *En una ventana angosta ya no se cortan los
  botones de la pantalla y las cámaras.*

## 0.3.0 · 2026-12-30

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
