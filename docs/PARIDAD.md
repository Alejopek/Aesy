# Paridad con KDE Connect

Una función figura como **lista** solo si anda entre los equipos reales, tiene pruebas y la revisó otro
proveedor. **Todavía no hay ninguna lista**: las de la etapa 1 están escritas, revisadas y probadas con un
Android 16 emulado, y les falta la prueba con el Redmi.

"Oficial" es KDE Connect 26.08.3 para PC, hablando con el daemon en una red virtual. "Falso" es un servidor de
prueba que imita al escritorio (avisos, música, volumen, compositor). "Emulado" es la app en un Android 16 de
Google contra el daemon y la ventana reales: no dice nada de HyperOS, del Wi-Fi ni de la batería.

| Función | Paquetes | Etapa | Estado | Probado hasta hoy |
|---|---|---|---|---|
| Descubrimiento y emparejamiento | `identity`, `pair` | 1 | Falta el teléfono | Oficial, entre dos Aesy y emulado, también con la app cerrada; hostil (`pruebas/hostil.sh`) |
| Conexión por IP y reconexión | `identity` | 1 | Falta el teléfono | Entre dos Aesy: 40 ms si el otro reinicia, 680 ms si se corta la red. Emulado: al cortar el Wi-Fi, al reiniciar Android y si la app se cae |
| Batería | `battery` | 1 | Falta el teléfono | Oficial y emulado |
| Ping | `ping` | 1 | Falta el teléfono | Oficial y emulado |
| Encontrar teléfono, también en silencio | `findmyphone.request` | 1 | Falta el teléfono | De la PC, oficial. Emulado en silencio y con No molestar; falta oírlo |
| Archivos y carpetas | `share.request`, `aesy.files` | 1 | Falta el teléfono | Entre dos Aesy, oficial, arrastrando a la ventana y emulado desde el menú compartir |
| Texto y enlaces | `share.request` | 1 | Falta el teléfono | Oficial y emulado |
| Portapapeles | `clipboard`, `clipboard.connect` | 1 | Falta el teléfono | De la PC, con compositor de prueba. Emulado con la app abierta y desde el mosaico |
| Notificaciones | `notification.*` | 1 | Falta el teléfono | De la PC, falso. Emulado: ver, responder un SMS y filtrar por app |
| Entrada remota | `mousepad.*` | 1 | Falta el teléfono | De la PC, con compositor de prueba. Emulado con teclado y con uno, dos y tres dedos: mover, clic, clic derecho y del medio, desplazar en los dos ejes y arrastrar |
| Multimedia | `mpris.*` | 1 | Falta el teléfono | De la PC, falso. Emulado en los dos sentidos |
| Volumen de la PC | `systemvolume.*` | 1 | Falta el teléfono | Falso y emulado |
| Archivos del teléfono | `sftp.*` | 2 | Pendiente | |
| Presentaciones | `presenter` | 2 | Pendiente | |
| Comandos | `runcommand.*` | 2 | Pendiente | |
| Pantalla del teléfono | scrcpy | 2 | Pendiente | |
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
| Carpetas enteras y confirmación | `aesy.files` | Se conserva la estructura y el que manda sabe que llegó completo |
| Colores compartidos | `aesy.theme` | El teléfono usa la paleta de la PC y cambia con ella |
| Latido | `aesy.beat` | Nota una conexión muerta y despierta al teléfono |

Se anuncian como capacidades: con un KDE Connect oficial no se mandan.
