# Paridad con KDE Connect

Una función figura como **lista** solo si anda entre los equipos reales, tiene pruebas y la revisó otro
proveedor. **Todavía no hay ninguna lista**: las de la etapa 1 están escritas, revisadas y probadas con un
Android 16 emulado, y en el Redmi falta medir lo que se indica.

"Usado en el Redmi" quiere decir que quien lo usa confirmó que anda, sin una medición aparte.

"Oficial" es KDE Connect 26.08.3 para PC, hablando con el daemon en una red virtual. "Falso" es un servidor de
prueba que imita al escritorio (avisos, música, volumen, compositor). "Emulado" es la app en un Android 16 de
Google contra el daemon y la ventana reales: no dice nada de HyperOS, del Wi-Fi ni de la batería.

| Función | Paquetes | Etapa | Estado | Probado hasta hoy |
|---|---|---|---|---|
| Descubrimiento y emparejamiento | `identity`, `pair` | 1 | Anda en el Redmi | Redmi, con KDE Connect abierto en los dos lados y Tailscale activo. Oficial, entre dos Aesy y emulado, también con la app cerrada; hostil (`pruebas/hostil.sh`) |
| Conexión por IP y reconexión | `identity` | 1 | Falta cortar el Wi-Fi | Redmi: 74 a 321 ms al reiniciar la PC. Entre dos Aesy: 40 ms si el otro reinicia, 680 ms si se corta la red. Emulado: al cortar el Wi-Fi, al reiniciar Android y si la app se cae |
| Batería | `battery` | 1 | Anda en el Redmi | Redmi, oficial y emulado |
| Ping | `ping` | 1 | Anda en el Redmi | Redmi, oficial y emulado |
| Encontrar teléfono, también en silencio | `findmyphone.request`, `aesy.ring` | 1 | Anda en el Redmi | Redmi: sonó estando en silencio. De la PC, oficial. Emulado en silencio y con No molestar |
| Archivos y carpetas | `share.request`, `aesy.files` | 1 | Anda en el Redmi | Redmi: 200 MB en los dos sentidos, con el mismo SHA-256; faltan carpetas. Las carpetas vacías no se mandan. Entre dos Aesy, oficial, arrastrando a la ventana y emulado desde el menú compartir |
| Texto y enlaces | `share.request` | 1 | Usado en el Redmi | Oficial y emulado |
| Portapapeles | `clipboard`, `clipboard.connect` | 1 | Usado en el Redmi | De la PC, con compositor de prueba. Emulado con la app abierta y desde el mosaico |
| Notificaciones | `notification.*` | 1 | Usado en el Redmi | Redmi, con muchas a la vez: por eso la ventana las agrupa por app. De la PC, falso. Emulado: ver, responder un SMS y filtrar por app |
| Entrada remota | `mousepad.*` | 1 | Usado en el Redmi | Redmi, sin medir la demora. De la PC, con compositor de prueba. Emulado con teclado y con uno, dos y tres dedos: mover, clic, clic derecho y del medio, desplazar en los dos ejes y arrastrar |
| Multimedia | `mpris.*` | 1 | Usado en el Redmi | Redmi, un video del navegador de la PC. De la PC, falso. Emulado en los dos sentidos |
| Volumen de la PC | `systemvolume.*` | 1 | Usado en el Redmi | Falso y emulado |
| Archivos del teléfono | `aesy.folder` en vez de `sftp.*` | 2 | Usado en el Redmi | Redmi: 331 fotos de `DCIM` (1,3 GB) a la PC, todas con el tamaño del original. Con mensajes propios: no anda con KDE Connect oficial. Entre dos servicios de Aesy reales (`pruebas/carpetas.sh`); ver «Carpetas compartidas» |
| Presentaciones | `presenter` | 2 | Pendiente | |
| Comandos | `runcommand.*` | 2 | Pendiente | |
| Pantalla y cámaras del teléfono | scrcpy | 2 | Usado en el Redmi | Redmi: las dos cámaras desde la ventana, abiertas ya derechas. Girando el teléfono en la mano, con y sin bloqueo de giro, las dos se enderezaron solas y el sensor se apagó al cerrarlas. Sin cable: vinculado con el código desde la ventana, y la cámara de atrás se abrió sola por Wi-Fi |
| SMS | `sms.*` | 2 | Pendiente | |
| Llamadas | `telephony.*` | 2 | Pendiente | |
| Señal | `connectivity_report` | 2 | Pendiente | |
| Bloqueo | `lock.*` | 2 | Pendiente | |
| Teclado de la PC en el teléfono | `mousepad.*` | 2 | Pendiente | |
| Contactos | `contacts.*` | Sin planear | | |
| Tableta gráfica | `digitizer.*` | Sin planear | | |

## Lo que KDE Connect no tiene

| Función | Paquete | Para qué |
|---|---|---|
| Hacerlo sonar y callarlo | `aesy.ring`, `aesy.ringing` | Los dos lados saben si está sonando, y cualquiera lo apaga |
| Imágenes | `aesy.picture` | Fotos e íconos de los avisos, y carátulas. Las que el reproductor da como dirección las baja el teléfono |
| Cámara derecha | `aesy.turn` | La imagen se endereza según cómo se sostiene el teléfono |
| Historial del portapapeles | `aesy.clips`, `aesy.clips.request` | Ver y volver a copiar lo último de la PC, desde los dos lados. Redmi: lista, tocar copia de verdad, lo marcado como contraseña no aparece y borrar en la PC vacía la página |
| Tailscale | ninguno | Encuentra a los equipos propios fuera de casa |
| Carpetas enteras y confirmación | `aesy.files` | Se conserva la estructura y el que manda sabe que llegó completo |
| Carpetas compartidas | `aesy.folder`, `aesy.folder.request` | Ver las carpetas elegidas del otro equipo, bajar y dejar archivos, en los dos sentidos. Entre dos servicios reales: permisos, enlaces, ocultos, no pisar, cambiar la carpeta por un enlace a mitad de camino y apagar mientras viaja. Emulado con el dedo: marcar una carpeta entera en el teléfono, 150 archivos con su subcarpeta en 7 s; y al revés, 300 desde la PC en unos 20 s (67 ms cada uno, los mismos al principio que al final), con las mismas sumas, un solo aviso al final, y «Parar todo», que cortó en 0,3 s y descartó lo que venía a medias. Emulado en los dos sentidos: elegir la carpeta en el selector de Android, bajar 40 MB con la misma suma, subir girando la pantalla en el medio, y dejar de compartir a mitad de un archivo, que se cortó en 40 ms y se descartó. La ventana, con un servicio de mentira. Falta el teléfono real |
| Colores compartidos | `aesy.theme` | El teléfono usa la paleta de la PC y cambia con ella |
| Preguntas de un agente de IA | ninguno (`aesy mcp`) | Estado y avisos, solo lectura y apagado de entrada. Con un servicio de mentira (`pruebas/mcp.sh`) y Claude Code contestando con esos datos. Con el Redmi conectado: 1 ms por pregunta, mirando solo cantidades |
| Latido | `aesy.beat` | Nota una conexión muerta y despierta al teléfono |

Se anuncian como capacidades: con un KDE Connect oficial no se mandan.
