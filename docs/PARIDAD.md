# Paridad con KDE Connect

Una función figura como **lista** solo si anda entre los equipos reales, tiene pruebas y la revisó otro
proveedor. **Todavía no hay ninguna lista**: las de la etapa 1 están escritas, probadas en la PC y revisadas,
y les falta la prueba con el Redmi.

"Oficial" es KDE Connect 26.08.3 para PC, hablando con el daemon en una red virtual. "Falso" es un servidor de
prueba que imita al escritorio (avisos, música, volumen, compositor).

| Función | Paquetes | Etapa | Estado | Probado hasta hoy |
|---|---|---|---|---|
| Descubrimiento y emparejamiento | `identity`, `pair` | 1 | Falta el teléfono | Oficial y entre dos Aesy; hostil (`pruebas/hostil.sh`) |
| Conexión por IP y reconexión | `identity` | 1 | Falta el teléfono | Entre dos Aesy: 40 ms si el otro reinicia, 680 ms si se corta la red |
| Batería | `battery` | 1 | Falta el teléfono | Oficial |
| Ping | `ping` | 1 | Falta el teléfono | Oficial |
| Encontrar teléfono, también en silencio | `findmyphone.request` | 1 | Falta el teléfono | De la PC, oficial. Que suene en silencio solo se ve en el teléfono |
| Archivos y carpetas | `share.request`, `aesy.files` | 1 | Falta el teléfono | Entre dos Aesy, oficial y arrastrando a la ventana |
| Texto y enlaces | `share.request` | 1 | Falta el teléfono | Oficial |
| Portapapeles | `clipboard`, `clipboard.connect` | 1 | Falta el teléfono | De la PC, con compositor de prueba. En Android, las reglas |
| Notificaciones | `notification.*` | 1 | Falta el teléfono | De la PC, falso. En Android, el filtro y los límites |
| Entrada remota | `mousepad.*` | 1 | Falta el teléfono | De la PC, con compositor de prueba. En Android, los gestos |
| Multimedia | `mpris.*` | 1 | Falta el teléfono | De la PC, falso. En Android, las reglas |
| Volumen de la PC | `systemvolume.*` | 1 | Falta el teléfono | Falso |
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
