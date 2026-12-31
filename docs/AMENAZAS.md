# Modelo de amenazas

Escrito antes que el código de red. Si una función nueva abre una entrada que no está acá, primero se
actualiza este documento.

## Qué protegemos

| Activo | Por qué importa |
|---|---|
| Clave privada de cada equipo | Quien la tenga se hace pasar por ese equipo |
| Lista de equipos emparejados y sus certificados | Decide en quién se confía |
| Entrada remota, comandos y scrcpy | Dan control de la PC o del teléfono |
| Archivos de ambos lados | Se pueden robar, pisar o plantar |
| Notificaciones, mensajes y portapapeles | Contienen códigos, contraseñas y conversaciones |

## Quién ataca

| Atacante | Puede | No puede |
|---|---|---|
| **A1. Wi-Fi hostil** | Leer, inventar, modificar, repetir y descartar todo el tráfico; anunciar cualquier ID | Romper TLS ni obtener la clave privada |
| **A2. Teléfono robado** | Usar todo lo que el teléfono tenía permitido | Superar los permisos dados en la PC |
| **A3. Equipo emparejado comprometido** | Mandar cualquier paquete, bien o mal formado, por una sesión legítima | Lo mismo que A2 |
| **A4. Otro usuario de la misma PC** | Conectarse a sockets locales, leer `/tmp`, ver argumentos en `/proc` | Leer archivos 0600 ajenos |
| **A5. App maliciosa en el teléfono** | Mandar intents, abrir puertos locales | Leer el almacenamiento privado de Aesy |

**Fuera de alcance:** root o kernel comprometido en cualquiera de los dos equipos, y acceso físico a una
PC desbloqueada.

**Riesgo aceptado:** Blood es pre-alpha. Un bug del compilador puede convertir código correcto en
inseguro. Se reduce con sanitizers, fuzzing y dejando las claves fuera de su memoria, pero no se elimina.

## Fronteras de confianza

1. UDP 1716, sin autenticar.
2. TCP antes de TLS, sin autenticar.
3. TLS con un equipo **no emparejado**: cifrado, pero con un desconocido.
4. TLS con un equipo emparejado: autenticado, **no** confiable (A3).
5. Socket Unix del IPC.
6. JNI e intents en Android.
7. Programas externos: `adb`, `scrcpy`, `sshfs`. Los abre la ventana, nunca el daemon: su unidad de systemd no puede
   ejecutar nada.
8. Sockets de otros programas de la PC que se leen: MPRIS, Quickshell (qué reproductor está elegido en Caelestia) y
   `tailscaled` (qué equipos hay).
9. La entrada y la salida estándar de `aesy mcp`, del lado de un agente de IA.

## Reglas

Cada regla tiene un identificador. Las pruebas lo nombran, para saber cuál cubre a cuál.

### Identidad y saludo

- **ID-1.** El ID anunciado, el del paquete previo a TLS, el del paquete dentro de TLS y el `CN` del
  certificado son el mismo. Si uno difiere, se corta. *(CVE-2025-66270)*
- **ID-2.** La versión del protocolo no cambia a mitad del saludo, y un equipo emparejado no puede volver
  con una versión menor.
- **ID-3.** Al emparejar se guarda el certificado completo. Un certificado distinto para un ID ya
  emparejado corta la conexión y pide emparejar de nuevo. Nunca se reemplaza solo.
- **ID-4.** TLS 1.2 como mínimo, certificado obligatorio en ambos lados, sin reanudación de sesión ni
  renegociación.
- **ID-5.** El ID cumple `[A-Za-z0-9_-]{32,38}`. Nunca se usa para armar una ruta sin validarlo antes.

### Datos sin autenticar

- **NA-1.** Nada recibido por las fronteras 1, 2 o 3 cambia datos guardados. *(CVE-2025-32899,
  CVE-2025-32900)*
- **NA-2.** Un anuncio UDP solo sirve para intentar una conexión. No actualiza nombre, tipo ni dirección de
  un equipo conocido. *(CVE-2025-32900)*
- **NA-3.** A un equipo sin emparejar solo se le aceptan paquetes `kdeconnect.pair`. Si ya aceptó un pedido nuestro y
  acá falta confirmar el código, lo que manda espera sin interpretarse, hasta 32 paquetes de 8 KiB; al rechazar o
  vencer se tira.
- **NA-4.** Desemparejar solo vale dentro de una sesión TLS con el certificado fijado. *(CVE-2025-32899)*

### Emparejamiento

- **PA-1.** El código de verificación sale de las dos claves públicas y de la marca de tiempo del pedido.
  Se muestra en ambos lados y lo confirma una persona **en cada uno**, también en el que pidió emparejar:
  que el otro equipo acepte no prueba que alguien haya comparado el código. *(CVE-2025-32898)*
- **PA-2.** La marca de tiempo tiene una tolerancia de 30 minutos y el pedido vence a los 30 segundos. Si el
  otro lado ya aceptó, la persona de este lado tiene 30 segundos más. El plazo se mira al confirmar, no solo
  con el reloj del motor. El pedido es entre dos certificados: si el mismo equipo se vuelve a conectar, sigue.
- **PA-3.** Un solo pedido pendiente por equipo. Mientras está vigente, repetirlo no renueva el plazo ni cambia el
  código. Vencido, uno nuevo empieza de cero, aunque traiga la misma marca: recordar las viejas no frenaría a
  nadie, porque quien puede repetirla puede elegir otra. Lo que protege es que cada uno venza y que una persona
  compare y confirme cada vez. En el teléfono, cada equipo suena como mucho una vez por minuto y entre todos, tres; el aviso dice cuántos esperan.
- **PA-4.** El nombre remoto se limpia, se recorta a 32 caracteres y se muestra entre comillas.

El código tiene 8 dígitos hexadecimales (32 bits) porque es lo que fija el protocolo. La marca de tiempo
impide preparar una colisión de antemano, y los límites PA-2 y PA-3 acotan los intentos.

### Entrada de red

- **LI-1.** Lo que un equipo pide y pesa mucho más que el pedido (historial, carátulas): 1 MiB por segundo.
  Paquete de identidad, o de un equipo sin emparejar: 8 KiB. Paquete normal: 1 MiB. Profundidad JSON: 16. Capacidades: 256.
  El límite se aplica **antes** de reservar memoria o de interpretar. En Android, lo que el motor todavía no
  atendió también tiene tope: 4 lecturas por conexión, 32 llamadas y 32 anuncios de desconocidos, aparte para que
  UDP, que se falsifica, no tape a TCP.
- **LI-2.** El saludo completo tiene 5 s y cada espera, su propio plazo.
- **LI-3.** Cada 500 ms, cuatro intentos por dirección (en un teléfono pueden convivir KDE Connect y Aesy) y uno por
  ID, 32 conexiones sin emparejar como máximo y 4 por
  dirección, y tablas de seguimiento acotadas.
- **LI-4.** Los mapas con claves de la red usan `std.SecureMap`. `core/` no usa mapas: recorre listas cortas
  y acotadas.
- **LI-5.** Un paquete inválido se descarta o corta la conexión. Nunca detiene el daemon.

### Permisos

- **PE-1.** Permisos por equipo y por función. Entrada remota, archivos, carpetas compartidas, portapapeles, comandos y scrcpy
  empiezan **apagados**.
- **PE-2.** El permiso se revisa en `core/`, en un único punto, al recibir y al enviar. Una respuesta vale para
  la conversación que se estaba viendo: si el aviso pasa a ser de otra, no sale. **Límite:** si una app no usa
  accesos directos, reutiliza el mismo aviso **y** la misma orden de respuesta para dos personas que se llaman
  igual, Android no da nada que las distinga.
- **PE-3.** Los comandos se definen en la PC. El teléfono manda un ID; nunca texto para ejecutar. Se lanzan
  con una lista de argumentos, sin shell.

### Enlaces y texto

- **EN-1.** Solo se abre `http://` o `https://`, y siempre porque una persona lo toca. Cualquier otro esquema
  se muestra como texto.
- **EN-2.** El texto ajeno se muestra sin interpretar: ni marcado en las notificaciones del escritorio ni
  secuencias de terminal.
- **EN-3.** Lo que un gestor de contraseñas marca como secreto en el portapapeles no se envía.

### Historial del portapapeles

- **PO-1.** Vive en la memoria del daemon de la PC: no se escribe en disco ni en el registro, y se pierde al cerrar la
  sesión. Son 30 textos y 1 MiB en total, de las últimas 24 horas. Lo de EN-3 tampoco entra. La ventana lo recibe por el
  IPC (LO-2) y puede borrarlo. Sin nadie emparejado no se guarda.
- **PO-2.** Se rige por el permiso del portapapeles. A un equipo se le manda solo si lo pide: primero una lista con 240
  caracteres de cada uno, y el texto entero del que elija. Pedir uno no cambia lo copiado en la PC. El teléfono no lo guarda:
  lo olvida al salir de esa página, al esconder la app o al cortarse la conexión, y la PC se lo vacía si se borra o se le saca el
  permiso. **Límite:** con ese permiso, un teléfono robado o comprometido ve
  también lo que se copió en la PC en el último día mientras no estaba conectado, y lo que mandaron los demás equipos.

### Imágenes

- **IM-1.** Una imagen ajena (cara, ícono, carátula) pesa a lo sumo 128 KiB y un millón de puntos. Se pide por su
  suma, y se descarta si no coincide. Se decodifica con ese tope, en la ventana y, si
  va en un aviso del escritorio, en el daemon.
- **IM-2.** La PC no baja nada de internet para mostrar una carátula: solo lee archivos locales. Si el reproductor da una
  dirección `https`, le pasa la dirección al teléfono y nada más.
- **IM-3.** El teléfono baja esa carátula, con un interruptor en Ajustes. La dirección la elige un programa de la PC, así
  que se trata como ajena: solo `https` en el puerto 443, con nombre y sin usuario ni IP escrita; el nombre no puede
  resolver a una red privada, local ni de Tailscale; sin proxy, sin seguir redirecciones, sin cookies; 2 MiB, 15 segundos y
  32 MiB por hora, contando lo que se baja y no sirve. La cuenta es del proceso: si Android lo cierra, empieza de nuevo.
  Apagar el interruptor corta la que está bajando y vacía la cola. Quien sirve la imagen ve la IP del teléfono y qué carátula pidió. **Límite:** un equipo de la propia
  red con IPv6 global no se distingue de uno de afuera; igual haría falta que tenga un certificado válido.

### Pantalla del teléfono

- **SC-1.** Empieza apagada por equipo, y encenderla obliga a leer qué expone la depuración. Desemparejarlo la apaga, y se
  vuelve a mirar justo antes de abrir. **Límite:** si se lo desempareja y se lo vuelve a emparejar con la ventana cerrada, la
  ventana no se entera y el permiso sigue como estaba. `adb` y `scrcpy` se lanzan
  con una lista de argumentos, sin shell. El número de serie lo da `adb` y se valida antes de usarlo; el nombre del
  equipo solo llega al título de la ventana, limpio. Nada que mande un teléfono puede abrirla.
- **SC-2.** Se lanza con `--no-clipboard-autosync`: si no, scrcpy pasaría el portapapeles aunque en Aesy esté apagado.
  Con la cámara, sin sonido: sería el micrófono.
- **SC-3.** Mientras se ve una cámara, el teléfono cuenta si está parado o acostado (0, 90, 180 o 270 grados) y qué modelo
  es, nada más, y solo a quien tiene el permiso de batería. Hay que pedírselo cada minuto: si la PC desaparece, el sensor se
  apaga. También se apaga si la cámara no abrió, si se cancela, si la imagen es de otro teléfono o donde no se la puede ir
  girando. Un teléfono que no dice cuál es no gira nada.
- **SC-4.** Sin cable se usa la depuración inalámbrica de Android 11, que va cifrada con TLS y pide vincular la PC una vez. Aesy
  nunca corre `adb tcpip`, que deja un puerto abierto sin cifrar. Enciende la depuración la persona, en el teléfono; la ventana
  avisa que abre un puerto en la red. El código son seis números y va a `adb` por su entrada, no como argumento: los argumentos
  los puede leer otro usuario de la PC. No se escribe en ningún lado y se borra al usarlo, al fallar o al salir. La dirección la dan
  los anuncios de la red; si en una misma respuesta hay más de un teléfono esperando un código, no se elige ninguno. Después se
  abre el que `adb` dice que se vinculó, aunque haya otro enchufado. **Límites:** en una red hostil alguien puede anunciarse como si
  fuera el teléfono. Puede impedir que se vinculen, y tiene un intento de adivinar el código por cada vez que se envía (`adb` usa
  SPAKE2). Y si la persona ya conectó un teléfono con `adb tcpip` por su cuenta, la ventana lo usa: no puede distinguirlo.

### Tailscale

- **TS-1.** Se pregunta por el socket local, solo para leer. Se llama solo a equipos en línea de la misma persona
  (mismo `UserID`), nunca a los compartidos por otros. Estar en Tailscale no da ningún permiso: hay que emparejar igual, y
  valen las mismas reglas. **Límite:** el nombre del equipo lo pone su dueño, así que se muestra como texto ajeno.

### Archivos

- **AR-1.** El nombre recibido se reduce a su último componente. Se rechazan vacío, `.`, `..`, `/`, `\`,
  NUL y caracteres de control.
- **AR-2.** Se escribe en un temporal dentro de la carpeta de destino, abierto sin seguir enlaces
  simbólicos y con creación exclusiva. El nombre final nunca pisa un archivo existente.
- **AR-3.** El tamaño declarado es un tope. Sobrar o faltar bytes invalida la transferencia.
- **AR-4.** La conexión de datos usa TLS con el certificado fijado del mismo equipo, y va siempre a la
  dirección de la sesión: el paquete solo elige el puerto, entre 1739 y 1764.
- **AR-5.** Dónde se guarda lo elige la persona en ese mismo equipo: ningún mensaje lo cambia, y en la PC tampoco el servicio.
  Nunca la carpeta personal entera ni una oculta. Si la elegida no se puede usar, va a Descargas y se avisa. La única
  excepción es una carpeta compartida: ahí el otro equipo puede dejar archivos (CA-5).

### Carpetas compartidas

Un equipo emparejado puede mirar las carpetas que la persona eligió en este, bajar archivos y dejar otros. Si a ese equipo lo
roban o lo comprometen, eso es lo que ve: por eso se comparte carpeta por carpeta y no el disco.

- **CA-1.** Un permiso propio por equipo, **apagado** de fábrica, y hace falta además el de archivos. Encenderlo acá no abre
  nada del otro lado. Sin ninguna carpeta elegida no se ve nada, aunque esté encendido. Apagarlo corta lo que esté pasando.
  **Límite:** en la PC una compartida se abre por su ruta cada vez: quien pueda escribir en la carpeta que la contiene puede
  reemplazarla por otra.
- **CA-2.** Qué se comparte se elige solo en el equipo que comparte, hasta 8 carpetas; ningún mensaje lo cambia. En la PC
  tiene que estar dentro de la carpeta personal o de un disco aparte (`/mnt`, `/media`, `/run/media`), y nunca es la personal
  entera ni algo oculto o dentro de algo oculto. Se decide con la ruta ya sin enlaces y en cada pedido. En Android es el
  permiso que da el selector del sistema. Quitar una en la app o en la ventana corta lo que esté pasando; editar el archivo a
  mano vale desde el pedido siguiente. Si la lista no se puede leer no se comparte nada, y la ventana no la reescribe.
- **CA-3.** Una ruta viaja como lista de hasta 17 nombres, contando la compartida y el archivo; un pedido nombra de 1 a 1000
  cosas de una misma carpeta, o compartidas enteras. Lo que está dentro de una carpeta pedida y pasa de los 17 no se manda, y
  se avisa. Un nombre vacío, `.`, `..`, con
  separadores, control o que empiece con punto descarta el paquete: no se corrige. Lo oculto (`.env`, `.git`) no se muestra
  ni se entrega. **Límite:** un nombre de más de 200 bytes tampoco aparece.
- **CA-4.** La PC baja nombre por nombre desde la carpeta ya abierta y no atraviesa ningún enlace: cambiar una carpeta por un
  enlace a mitad de camino no lleva a otro lado. Un enlace no se muestra. Solo se entregan archivos comunes. Una ruta que no
  existe y una que no se comparte se contestan igual. Una carpeta pedida se abre recién cuando le toca, de a una, y cada
  cosa de adentro se vuelve a abrir desde la compartida al mandarla, comprobando otra vez que se comparta. En Android lo nombrado se
  busca por nombre desde la compartida, y lo de adentro se abre con el identificador que dio el proveedor al listarlo, que
  nunca viaja por la red; el proveedor comprueba que siga dentro del árbol elegido.
- **CA-5.** Se puede ver, bajar y dejar; no se puede borrar, renombrar, pedir que se cree una carpeta vacía ni pisar. Lo que se deja cumple
  AR-1 a AR-4, tampoco puede ser oculto y nunca nace ejecutable. **Límite:** quien puede dejar archivos en una carpeta de
  código puede dejar uno que después alguien ejecute; se avisa al elegirla. En la PC, el encierro del servicio solo deja
  escribir en las elegidas. **Límite:** la carpeta se crea antes que el archivo, así que si falla el primero puede quedar
  vacía. Bajar una carpeta que ya está en Descargas la completa sin pisar nada y los repetidos quedan numerados, también si
  la de antes vino de otro equipo.
- **CA-6.** Hasta 1000 nombres por respuesta, primero las carpetas y después los archivos del más nuevo al más viejo, elegidos
  entre los primeros 5000 que se miran; si falta algo, se dice. Lo pedido en espera llega a 10000 cosas por equipo, con un cupo
  para cada uno: así ninguno deja sin lugar a otro ni a lo que manda la persona, que además sale antes que lo que el otro
  tiene en espera. También llega a 4 MiB de rutas y nombres por equipo, porque con rutas enormes 10000 no entran en memoria.
  Lo que no entra o no se puede mandar se avisa una vez por cada nombre pedido; al dejar de compartir, una vez por cada carpeta
  desde la que se pidió. `stop` saca todo lo que ese equipo pidió y corta lo que se esté mandando por eso; no toca lo
  demás. **Límite:** en Android, de una carpeta con más de 5000 cosas salen las primeras y se avisa. En la
  PC cada lista cuenta 128 KiB del cupo de LI-1; en Android se contestan hasta ocho listas por segundo. Los nombres ajenos se
  muestran como texto (EN-2) y no se registran (RE-1). **Límite:** una carpeta de red que no contesta frena al servicio, que tiene un solo hilo.

### Equipo local

- **LO-1.** Claves y equipos emparejados en `~/.local/share/aesy`, carpeta 0700 y archivos 0600.
- **LO-2.** IPC por socket Unix en `$XDG_RUNTIME_DIR`, 0600, verificando el UID con `SO_PEERCRED`.
- **LO-3.** El daemon corre sin root, con una unidad de systemd restringida.
- **LO-4.** En Android, la clave no sale de Android Keystore si la negociación TLS lo permite. Los
  componentes no se exportan, salvo los que el sistema exige.

### Registro y privacidad

- **RE-1.** No se registran contenido de notificaciones, mensajes, portapapeles, nombres de archivo ni
  claves. Los ID se abrevian a 6 caracteres.
- **RE-2.** Sin telemetría ni servidores externos. Hay dos excepciones, y las dos se ven en Ajustes: las carátulas de
  internet (IM-3) y «Buscar actualización» (RE-3).
- **RE-3.** Aesy no busca actualizaciones por su cuenta. Al tocar el botón se hace un solo pedido de encabezados a
  `github.com`, sin seguir a dónde manda y sin leer ningún contenido: GitHub ve la dirección de internet del equipo y nada
  de Aesy. La respuesta tiene que ser una versión de este repositorio, con tres números; si no, se descarta. Aesy no baja
  ni instala nada: abre la página en el navegador.

### Agente de IA

`aesy mcp` le deja a un asistente preguntar por el teléfono (MCP por la entrada y la salida estándar). Frontera nueva: lo
que entra por la entrada estándar lo escribe un programa guiado por un modelo, y lo que sale se va a su proveedor.

- **AG-1.** Empieza apagado. El permiso es `agente.json` (`{"on":true,"notices":false}`) en la carpeta de ajustes. Si
  falta, no se puede leer, pesa más de 4 KiB o no es JSON, todo está apagado. Un campo que no es booleano vale apagado, y
  `notices` sin `on` no vale. Apagado, no se conecta siquiera al servicio. **Límite:** la carpeta sale de `XDG_CONFIG_HOME`; si
  el agente arranca `aesy mcp` sin esa variable y la persona la tiene cambiada, vale el `agente.json` de `~/.config/aesy`.
- **AG-2.** El permiso se lee en cada llamada: apagarlo corta en la siguiente, sin reiniciar nada.
- **AG-3.** Solo lectura. No hay herramienta para el portapapeles, ni para mandar, borrar, contestar, hacer sonar o
  emparejar. De los equipos se cuentan solo los emparejados.
- **AG-4.** Un aviso lo escribe otra persona y puede traer órdenes para el agente. Los textos ajenos van en campos JSON
  propios, nunca dentro de una frase nuestra, y el resultado dice que son datos de terceros y no instrucciones.
  **Límite:** eso ayuda pero no lo garantiza; por eso no hay ninguna herramienta que haga algo (AG-3).
- **AG-5.** Línea de entrada de hasta 64 KiB (lo que sobra se descarta sin guardarlo), profundidad JSON de LI-1, hasta 50
  avisos, cada texto recortado sin partir un carácter y el resultado entero hasta 64 KiB.
- **AG-6.** El servicio tiene 5 s para contar lo que sabe; si no, la llamada falla. Nada de lo que pasa por acá se escribe
  en un registro ni en la salida de errores (RE-1).

**Límite:** un agente que ya puede correr comandos como la persona puede usar `aesy watch` o hablarle al socket (LO-2), y
también cambiar `agente.json`. El interruptor vale para el que solo tiene MCP, y evita entregarle los avisos sin querer. Y
lo que el agente lee se va a su proveedor.

## Pruebas de regresión obligatorias

| CVE | Prueba | Regla |
|---|---|---|
| [CVE-2025-66270](https://kde.org/info/security/advisory-20251128-1.txt) | ID distinto antes y después de TLS, y distinto del `CN`: se corta | ID-1 |
| [CVE-2025-32898](https://kde.org/info/security/advisory-20250418-3.txt) | El código cambia con la marca de tiempo; marca vieja o ausente: se rechaza | PA-1, PA-2 |
| [CVE-2025-32899](https://kde.org/info/security/advisory-20250418-1.txt) | Anuncio UDP inválido con el ID de un equipo emparejado: sigue emparejado | NA-1, NA-4 |
| [CVE-2025-32900](https://kde.org/info/security/advisory-20250418-2.txt) | Anuncio UDP con otro nombre: el nombre mostrado no cambia | NA-2 |

## Qué expone scrcpy

La depuración USB le da a la PC autorizada control casi total del teléfono: instalar apps, leer datos
compartidos y ver la pantalla. La inalámbrica suma un puerto en la red. Aesy no activa ninguna de las dos, explica esto
antes de usarlas y recuerda apagarlas.
