"""Los casos de pruebas/escritorio.sh. Los servicios arrancan después que el daemon, que tiene que encontrarlos solo."""
import base64, glob, hashlib, json, os, re, socket, struct, statistics, subprocess, sys, threading, time

tmp = sys.argv[1]
fallas = 0


def prueba(que, bien, detalle="", vital=False):
    """Sin una `vital` las demás solo esperarían para fallar."""
    global fallas
    fallas += not bien
    print(f"{'OK   ' if bien else 'FALLA'} {que}" + ("" if bien or not detalle else f" ({detalle})"), flush=True)
    if vital and not bien:
        sys.exit(1)


class Cinta:
    """Líneas que llegan de otro proceso, con la hora de llegada."""

    def __init__(self):
        self.lineas, self.hay = [], threading.Condition()

    def leer(self, archivo):
        def bucle():
            for linea in archivo:
                with self.hay:
                    self.lineas.append((time.perf_counter(), linea.rstrip("\n")))
                    self.hay.notify_all()
        threading.Thread(target=bucle, daemon=True).start()

    def marca(self):
        return len(self.lineas)

    def espera(self, que, desde=0, plazo=3.0):
        """La primera línea desde `desde` que cumple `que`: un texto que empieza así, o una función."""
        cumple = que if callable(que) else lambda linea: linea.startswith(que)
        fin = time.perf_counter() + plazo
        with self.hay:
            while True:
                for hora, linea in self.lineas[desde:]:
                    if cumple(linea):
                        return hora, linea
                resta = fin - time.perf_counter()
                if resta <= 0 or not self.hay.wait(resta):
                    return None

    def ausente(self, que, desde=0, plazo=0.4):
        return self.espera(que, desde, plazo) is None


class Daemon:
    def __init__(self, lado):
        self.ruta, self.cinta = f"{tmp}/{lado}/aesy.sock", Cinta()
        mira = self.abrir()
        mira.sendall(b'{"do":"watch"}\n')
        self.cinta.leer(mira.makefile(encoding="utf-8"))
        self.pide = self.abrir()
        self.lee = self.pide.makefile(encoding="utf-8")
        _, linea = self.cinta.espera('{"event":"devices"')
        self.otro = json.loads(linea)["devices"][0]["id"]

    def abrir(self):
        s = socket.socket(socket.AF_UNIX)
        s.connect(self.ruta)
        return s

    def pedir(self, do, **datos):
        self.pide.sendall((json.dumps({"do": do, "id": self.otro, **datos}, ensure_ascii=False) + "\n").encode())
        return json.loads(self.lee.readline())

    def manda(self, tipo, **cuerpo):
        r = self.pedir("send", packet={"type": tipo if tipo.startswith("aesy.") else f"kdeconnect.{tipo}", "body": cuerpo})
        if not r["ok"]:
            print(f"      (no salió {tipo}: {r})")
        return r["ok"]

    def paquete(self, tipo, desde=0, plazo=3.0, **cuerpo):
        """Espera un paquete recibido con al menos esos campos."""
        def cumple(linea):
            e = json.loads(linea)
            if e.get("event") != "packet" or e["packet"]["type"] not in (tipo, f"kdeconnect.{tipo}"):
                return False
            return all(e["packet"]["body"].get(k) == v for k, v in cuerpo.items())
        return self.cinta.espera(cumple, desde, plazo)

    def evento(self, desde=0, plazo=3.0, **campos):
        def cumple(linea):
            e = json.loads(linea)
            return all(e.get(k) == v for k, v in campos.items())
        return self.cinta.espera(cumple, desde, plazo)

    def equipo(self):
        with self.cinta.hay:
            listas = [l for _, l in self.cinta.lineas if l.startswith('{"event":"devices"')]
        return next(d for d in json.loads(listas[-1])["devices"] if d["id"] == self.otro)


class Servicio:
    ORDENES = {
        "compositor": [f"{tmp}/compositor", "wayland-0"],
        "compositor del teléfono": [f"{tmp}/compositor", "wayland-0"],
        "bus": [f"{tmp}/falsos", "dbus", f"{tmp}/a/bus", str(os.getuid()), f"{tmp}/bus.ctl"],
        "sonido": [f"{tmp}/falsos", "pulse", f"{tmp}/a/pulse/native", f"{tmp}/sonido.ctl"],
    }

    def __init__(self, nombre):
        self.nombre, self.cinta = nombre, Cinta()
        self.prender()

    def prender(self):
        self.p = subprocess.Popen(self.ORDENES[self.nombre], stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True,
                                  env={**os.environ, "XDG_RUNTIME_DIR": f"{tmp}/{'b' if 'teléfono' in self.nombre else 'a'}"})
        self.cinta.leer(self.p.stdout)

    def apagar(self):
        self.p.kill()
        self.p.wait()

    def orden(self, linea):
        if self.p.stdin and self.nombre.startswith("compositor"):
            self.p.stdin.write(linea + "\n")
            self.p.stdin.flush()
            return
        with socket.socket(socket.AF_UNIX) as s:
            s.connect(f"{tmp}/{self.nombre}.ctl")
            s.sendall((linea + "\n").encode())


with open(f"{tmp}/bus.conf", "w") as f:
    f.write(f"""<!DOCTYPE busconfig PUBLIC "-//freedesktop//DTD D-Bus Bus Configuration 1.0//EN" "http://www.freedesktop.org/standards/dbus/1.0/busconfig.dtd">
<busconfig><type>session</type><listen>unix:path={tmp}/a/bus</listen><auth>EXTERNAL</auth>
<policy context="default"><allow send_destination="*" eavesdrop="true"/><allow eavesdrop="true"/><allow own="*"/></policy></busconfig>""")
dbus = subprocess.Popen(["dbus-daemon", f"--config-file={tmp}/bus.conf", "--nofork", "--nopidfile"])
while not os.path.exists(f"{tmp}/a/bus"):
    time.sleep(0.02)
os.makedirs(f"{tmp}/a/pulse", exist_ok=True)

subprocess.run(["magick", "-size", "900x450", "plasma:red-blue", f"{tmp}/caratula.jpg"], check=True)
pc, tel = Daemon("a"), Daemon("b")
comp, comp_tel, bus, sonido = [Servicio(n) for n in ("compositor", "compositor del teléfono", "bus", "sonido")]
raton = "mousepad.request"


def llega_al_compositor(plazo):
    """Manda un movimiento distinto cada vez hasta que uno llega: así no confunde uno viejo con uno nuevo."""
    fin = time.time() + plazo
    while time.time() < fin:
        desde = comp.cinta.marca()
        tel.manda(raton, dx=3, dy=3)
        if comp.cinta.espera("motion 3 3", desde, 0.2):
            return True
    return False


def nota(texto, desde=0, plazo=3.0):
    """El número de una notificación mostrada que contiene `texto`."""
    hallada = bus.cinta.espera(lambda l: l.startswith("notify ") and texto in l, desde, plazo)
    return hallada and hallada[1].split()[1]


fin, hallados = time.time() + 8, False
while time.time() < fin and not hallados:
    desde = bus.cinta.marca()
    tel.manda("ping", message="¿hay alguien?")
    hallados = nota("hay alguien", desde, 0.3) is not None
prueba("los servicios que arrancan después se encuentran solos", hallados, vital=True)

# PE-2: el permiso rige también para mandar. Acá se prueba el del que recibe.
tel.pedir("allow", feature="input", on=True)
desde = pc.cinta.marca()
for _ in range(3):
    tel.manda(raton, dx=7, dy=-4)
pc.evento(event="blocked", feature="input")
time.sleep(0.3)
veces = sum('"blocked"' in l and '"input"' in l for _, l in pc.cinta.lineas[desde:])
prueba("PE-1: la entrada apagada avisa una sola vez", veces == 1, f"{veces} avisos")
permiso = nota("no tiene permiso")
prueba("PE-1: una notificación ofrece prenderla", permiso is not None, vital=True)
prueba("PE-1: nada llegó al compositor", comp.cinta.ausente("motion"))
tel.pedir("allow", feature="clipboard", on=True)
tel.manda("clipboard", content="prohibido")
prueba("PE-1: ni al portapapeles", comp.cinta.ausente("clipboard prohibido"))
bus.orden(f"act {permiso} allow")
prueba("permitir desde la notificación prende la función", pc.cinta.espera(lambda l: '"devices"' in l and '"input"' in l) is not None)
pc.pedir("allow", feature="clipboard", on=True)
with open(f"{tmp}/energia/BAT0/capacity", "w") as f:
    f.write("45\n")
def pinta(**colores):
    """Escribe la paleta como Caelestia: otro archivo y lo renombra encima."""
    base = {k: "101010" for k in ("surface", "surfaceContainerLow", "surfaceContainerHigh")}
    base |= {k: "f0f0f0" for k in ("onSurface", "onSurfaceVariant", "outline", "primary", "primaryContainer", "secondary", "tertiary", "error")}
    base |= {k: "101010" for k in ("onPrimary", "onPrimaryContainer", "onSecondary", "onTertiary", "onError")}
    ruta = f"{tmp}/estado/caelestia/scheme.json"
    with open(ruta + ".tmp", "w") as f:
        json.dump({"name": "x", "mode": "dark", "colours": base | colores}, f)
    os.replace(ruta + ".tmp", ruta)


def paleta(primario, desde=0, plazo=3.0):
    def cumple(linea):
        e = json.loads(linea)
        return e.get("event") == "packet" and e["packet"]["type"] == "aesy.theme" and e["packet"]["body"]["colours"][6] == primario
    return tel.cinta.espera(cumple, desde, plazo) is not None


pinta(primary="9ccfd5")
prueba("el teléfono recibe los colores de Caelestia", paleta(0x9CCFD5))
pinta(primary="ffb4a8")
prueba("un cambio de colores llega solo al teléfono", paleta(0xFFB4A8))
cambio_bateria = time.time()

# Entrada.
prueba("mover", llega_al_compositor(8), vital=True)
for que, pedido, sale in [
    ("desplazar: arriba en KDE Connect es negativo en Wayland", {"scroll": True, "dx": 0, "dy": 4}, "axis 0 -4"),
    ("clic", {"singleclick": True}, "button 272 1"),
    ("clic derecho", {"rightclick": True}, "button 273 0"),
    ("clic del medio", {"middleclick": True}, "button 274 0"),
    ("mantener", {"singlehold": True}, "button 272 1"),
    ("soltar", {"singlerelease": True}, "button 272 0"),
    ("acentos", {"key": "ñandú"}, "text ñ"),
    ("emoji", {"key": "😀"}, "text 😀"),
    ("Control y flecha izquierda", {"specialKey": 4, "ctrl": True}, "key 105 Left mods=4"),
]:
    desde = comp.cinta.marca()
    tel.manda(raton, **pedido)
    prueba(que, comp.cinta.espera(sale, desde) is not None, [l for _, l in comp.cinta.lineas[desde:]])
desde = comp.cinta.marca()
tel.manda(raton, doubleclick=True)
comp.cinta.espera("button 272 0", desde)
time.sleep(0.1)
botones = [l for _, l in comp.cinta.lineas[desde:]]


def suelta(que, cortar):
    """Con el botón apretado desde el teléfono, algo lo saca de juego."""
    desde = comp.cinta.marca()
    tel.manda(raton, singlehold=True)
    apretado = comp.cinta.espera("button 272 1", desde)
    cortar()
    prueba(que, apretado is not None and comp.cinta.espera("button 272 0", desde) is not None)


prueba("doble clic", botones == ["button 272 1", "button 272 0"] * 2, botones)
desde = tel.cinta.marca()
tel.manda(raton, dx=1, dy=1, sendAck=True)
prueba("confirma cuando se lo piden", tel.paquete("mousepad.echo", desde, isAck=True) is not None)
suelta("quitar el permiso en medio de un arrastre suelta el botón", lambda: pc.pedir("allow", feature="input", on=False))
pc.pedir("allow", feature="input", on=True)

ida_y_vuelta = []
for _ in range(50):
    t = time.perf_counter()
    tel.pedir("nada")
    ida_y_vuelta.append((time.perf_counter() - t) * 1000)
tiempos = []
for i in range(1, 201):
    desde, t = comp.cinta.marca(), time.perf_counter()
    tel.manda(raton, dx=i, dy=9)
    llegada = comp.cinta.espera(f"motion {i} 9", desde)
    if llegada:
        tiempos.append((llegada[0] - t) * 1000)
tiempos.sort()
p95 = tiempos[int(len(tiempos) * 0.95)] if tiempos else 0
prueba("200 movimientos, p95 por debajo de 20 ms", len(tiempos) == 200 and p95 < 20)
print(f"      mediana {statistics.median(tiempos or [0]):.2f} ms, p95 {p95:.2f} ms, llegaron {len(tiempos)} (red virtual, sin Wi-Fi; el IPC solo: {statistics.median(ida_y_vuelta):.2f} ms)")

# Portapapeles.
desde = tel.cinta.marca()
tel.manda("clipboard", content="del teléfono")
prueba("portapapeles del teléfono a la PC", comp.cinta.espera("clipboard del teléfono") is not None)
prueba("sin eco", comp_tel.cinta.ausente("clipboard"))
tel.manda("clipboard.connect", content="viejo", timestamp=1)
prueba("el de una conexión vieja no pisa", comp.cinta.ausente("clipboard viejo"))
tel.manda("clipboard.connect", content="nuevo", timestamp=int(time.time() * 1000) + 60000)
prueba("el más nuevo sí", comp.cinta.espera("clipboard nuevo") is not None)
comp.orden("secret contraseña")
prueba("EN-3: lo secreto no sale", comp_tel.cinta.ausente("clipboard contraseña"))
comp.orden("copy de la PC")
prueba("portapapeles de la PC al teléfono", comp_tel.cinta.espera("clipboard de la PC") is not None)

# El historial. Lo prohibido, lo viejo y lo secreto de recién no tienen que estar.
def historial(hallada):
    e = json.loads(hallada[1]) if hallada else {}
    return [(c["text"], "from" in c) for c in e.get("packet", {}).get("body", e).get("clips", [])]


todo = [("de la PC", False), ("nuevo", True), ("del teléfono", True)]
desde = tel.cinta.marca()
tel.manda("aesy.clips.request", list=True)
hallada = tel.paquete("aesy.clips", desde)
prueba("PO-1, EN-3: el teléfono ve lo que se copió, sin lo secreto", historial(hallada) == todo, str(historial(hallada)))
numeros = {c["text"]: c["no"] for c in json.loads(hallada[1])["packet"]["body"]["clips"]}
desde, aca = comp_tel.cinta.marca(), comp.cinta.marca()
tel.manda("aesy.clips.request", take=numeros["del teléfono"])
prueba("PO-2: elige uno y llega entero", comp_tel.cinta.espera("clipboard del teléfono", desde) is not None)
prueba("PO-2: sin tocar lo copiado en la PC", comp.cinta.ausente("clipboard", aca))
desde, aca, novedades = comp_tel.cinta.marca(), comp.cinta.marca(), pc.cinta.marca()
pc.pedir("clip", no=numeros["nuevo"])
prueba("desde la ventana se vuelve a copiar en los dos", comp.cinta.espera("clipboard nuevo", aca) is not None and comp_tel.cinta.espera("clipboard nuevo", desde) is not None)
hallada = pc.evento(novedades, event="clips")
prueba("y pasa al principio", historial(hallada) == [("nuevo", False), todo[0], todo[2]], str(historial(hallada)))
prueba("uno que no está se dice", pc.pedir("clip", no=numeros["nuevo"]) == {"ok": False, "why": "gone"})
desde = tel.cinta.marca()
tel.manda("aesy.clips.request", take=numeros["nuevo"])
prueba("y el teléfono recibe la lista de ahora", historial(tel.paquete("aesy.clips", desde)) == historial(hallada))


def copia(texto):
    """Lo copia en la PC y devuelve su número, o nada si al teléfono no se le ofrece."""
    novedades = pc.cinta.marca()
    comp.orden("copy " + texto)
    pc.evento(novedades, event="clips")
    desde = tel.cinta.marca()
    tel.manda("aesy.clips.request", list=True)
    primero = json.loads(tel.paquete("aesy.clips", desde)[1])["packet"]["body"]["clips"][0]
    return primero["no"] if texto.startswith(primero["text"].rstrip("…")) else None, primero["text"]


comp.orden("secret otra contraseña")
time.sleep(0.2)
novedades, aca = pc.cinta.marca(), comp.cinta.marca()
ultimo = json.loads(hallada[1])["clips"][0]["no"]
prueba("elegir el último después de copiar algo secreto lo copia de verdad", pc.pedir("clip", no=ultimo)["ok"] and comp.cinta.espera("clipboard nuevo", aca) is not None)
largo = "largo " + "x" * 3000 + " fin"
no, muestra = copia(largo)
prueba("PO-2: en la lista va un recorte", no is not None and len(muestra) <= 241 and "fin" not in muestra, muestra[-20:])
copia("otra cosa")
comp_tel.cinta.espera("clipboard otra cosa")
desde = comp_tel.cinta.marca()
tel.manda("aesy.clips.request", take=no)
prueba("PO-2: y al elegirlo, el texto entero", comp_tel.cinta.espera("clipboard " + largo, desde) is not None)
prueba("uno que el portapapeles del teléfono no acepta no se ofrece", copia("enorme " + "y" * 270000)[0] is None)
time.sleep(1.1)
desde = tel.cinta.marca()
for _ in range(200):
    tel.manda("aesy.clips.request", list=True)
time.sleep(1.1)
llegaron = sum('"aesy.clips"' in linea for _, linea in tel.cinta.lineas[desde:])
prueba("LI-1: pedirlo sin parar no hace trabajar de más", 1 <= llegaron <= 66, str(llegaron))
desde = tel.cinta.marca()
pc.pedir("allow", feature="clipboard", on=False)
prueba("PE-1: al sacar el permiso se vacía lo que el teléfono tenía a la vista", tel.paquete("aesy.clips", desde, clips=[]) is not None)
desde = tel.cinta.marca()
tel.manda("aesy.clips.request", list=True)
tel.manda("aesy.clips.request", take=no)
prueba("PE-1: sin el permiso no hay historial", tel.paquete("aesy.clips", desde, 0.4) is None)
prueba("PE-1: ni se puede elegir uno", tel.paquete("clipboard", desde, 0.1) is None)
pc.pedir("allow", feature="clipboard", on=True)
desde = tel.cinta.marca()
pc.pedir("clips_clear")
prueba("al borrar, el teléfono deja de mostrarlo", tel.paquete("aesy.clips", desde, clips=[]) is not None)
desde = tel.cinta.marca()
tel.manda("aesy.clips.request", list=True)
hallada = tel.paquete("aesy.clips", desde)
prueba("borrado, no queda nada", hallada is not None and historial(hallada) == [])
with open(f"{tmp}/a.log") as f:
    registro = f.read()
prueba("RE-1: nada de esto quedó en el registro", not any(t in registro for t in ("de la PC", "del teléfono")))

# Multimedia y volumen.
desde = tel.cinta.marca()
tel.manda("mpris.request", requestPlayerList=True)
prueba("lista de reproductores", tel.paquete("mpris", desde, playerList=["Fake Player"]) is not None)
tel.manda("mpris.request", player="Fake Player", requestNowPlaying=True)
prueba("qué suena", tel.paquete("mpris", desde, title="Fake Track", isPlaying=True) is not None)
desde = tel.cinta.marca()
tel.manda("mpris.request", player="Fake Player", action="Pause")
prueba("pausar, y se entera el teléfono", bus.cinta.espera("mpris_pause") is not None and tel.paquete("mpris", desde, isPlaying=False) is not None)

# Imágenes: la clave va con lo que suena, y la imagen solo si se la piden.
def clave(datos):
    return hashlib.sha256(datos).digest()[:16].hex()


hallada = tel.cinta.espera(lambda l: '"aesyArt":"' in l and '"aesyArt":""' not in l)
arte = hallada and json.loads(hallada[1])["packet"]["body"]["aesyArt"]
prueba("el teléfono recibe la clave de la carátula", bool(arte), vital=True)
tel.pedir("picture", of="player", key="0" * 32)
tel.pedir("picture", of="notice", key=arte)
prueba("no se piden claves que el otro no nombró", tel.evento(event="picture", plazo=0.4) is None)
tel.pedir("picture", of="player", key=arte)
llego = tel.evento(event="picture", key=arte)
datos = base64.b64decode(json.loads(llego[1])["data"]) if llego else b""
prueba("la carátula llega y es la de esa clave", clave(datos) == arte)
medidas = subprocess.run(["magick", "identify", "-format", "%m %wx%h", "-"], input=datos, capture_output=True, text=False).stdout.decode()
prueba("achicada y entera", medidas == "JPEG 320x160", medidas)
prueba("la segunda vez no viaja", tel.pedir("picture", of="player", key=arte).get("key") == arte)

# IM-2: la que está en internet no la baja la PC. Va la dirección, y de clave su suma.
portada = "https://portadas.ejemplo/a=w544?b=1"
desde = tel.cinta.marca()
bus.orden(f"arte {portada}")
prueba("IM-2: de una portada de internet va la dirección", tel.paquete("mpris", desde, albumArtUrl=portada, aesyArt=clave(portada.encode())) is not None)
tel.pedir("picture", of="player", key=clave(portada.encode()))
prueba("IM-2: y la imagen no la da la PC", tel.evento(desde, event="picture", key=clave(portada.encode()), plazo=0.4) is None)
desde = tel.cinta.marca()
bus.orden("arte http://portadas.ejemplo/a")
prueba("IM-2: sin https no va nada", tel.paquete("mpris", desde, albumArtUrl="", aesyArt="") is not None)

# La cámara derecha: la ventana pregunta y el teléfono cuenta cómo está parado.
desde, desde_t = pc.cinta.marca(), tel.cinta.marca()
pc.manda("aesy.turn.request", on=True)
prueba("el teléfono se entera de que le miran la cámara", tel.paquete("aesy.turn.request", desde_t, on=True) is not None)
tel.manda("aesy.turn", turn=270)
prueba("la ventana sabe cómo está parado", pc.paquete("aesy.turn", desde, turn=270) is not None)

# El elegido en Caelestia pasa al frente aunque no sea el primero.
shell = socket.socket(socket.AF_UNIX)
os.makedirs(f"{tmp}/a/quickshell/by-id/muerto")
os.makedirs(f"{tmp}/a/quickshell/by-id/vivo")
shell.bind(f"{tmp}/a/quickshell/by-id/vivo/ipc.sock")
shell.listen(4)


def caelestia():
    nombre = "org.mpris.MediaPlayer2.otro".encode("utf-16-be")
    while True:
        s, _ = shell.accept()
        s.recv(4096)
        s.sendall(b"\x05\x00" + struct.pack(">I", len(nombre)) + nombre)
        s.close()


threading.Thread(target=caelestia, daemon=True).start()
desde = tel.cinta.marca()
bus.orden("otro")
prueba("el reproductor elegido en Caelestia va primero", tel.paquete("mpris", desde, 8, playerList=["Fake Player (2)", "Fake Player"]) is not None)
tel.manda("systemvolume.request", requestSinks=True)
prueba("lista de salidas", tel.cinta.espera(lambda l: '"sinkList"' in l and "speakers" in l, desde) is not None)
tel.manda("systemvolume.request", name="speakers", volume=50000)
prueba("cambiar el volumen", sonido.cinta.espera("volume speakers 50000") is not None)
desde = tel.cinta.marca()
sonido.orden("setvol speakers 44000")
prueba("el volumen cambiado en la PC llega solo", tel.paquete("systemvolume", desde, name="speakers", volume=44000) is not None)

# Encontrar la PC.
desde, desde_t = sonido.cinta.marca(), tel.cinta.marca()
tel.manda("findmyphone.request")
prueba("encontrar la PC suena", sonido.cinta.espera("play ", desde) is not None)
prueba("y el teléfono sabe que está sonando", tel.paquete("aesy.ringing", desde_t, on=True) is not None)
bus.orden(f"act {nota('busca esta PC')} stop")
prueba("se detiene desde la notificación", sonido.cinta.espera("hush ", desde) is not None and tel.paquete("aesy.ringing", desde_t, on=False) is not None)
desde, desde_t = sonido.cinta.marca(), tel.cinta.marca()
tel.manda("aesy.ring", on=True)
sono = sonido.cinta.espera("play ", desde)
tel.manda("aesy.ring", on=False)
prueba("el mismo botón la prende y la apaga", sono is not None and sonido.cinta.espera("hush ", desde) is not None and tel.paquete("aesy.ringing", desde_t, on=False) is not None)

# Notificaciones.
tel.manda("ping", message="hola <b>vos</b>")
prueba("EN-2: el texto ajeno va escapado", nota("hola &lt;b&gt;vos&lt;/b&gt;") is not None)
tel.manda("share.request", url="https://ejemplo.org/a?b=1")
enlace = nota("Enlace recibido")
prueba("EN-1: un enlace no se abre solo", bus.cinta.ausente("OpenURI"))
bus.orden(f"act {enlace} open")
prueba("EN-1: se abre al tocar", bus.cinta.espera("OpenURI https://ejemplo.org/a?b=1") is not None)
tel.manda("share.request", url="file:///etc/passwd")
raro = nota("Texto recibido")
bus.orden(f"act {raro} open")
prueba("EN-1: otro esquema es solo texto", raro is not None and bus.cinta.ausente("OpenURI file"))
desde = tel.cinta.marca()
aviso = dict(id="n1", appName="Mensajes", title="Ana", text="¿venís?", isClearable=True, actions=["Marcar leído"], requestReplyId="r1")
prueba("un aviso del teléfono sale por la red", tel.manda("notification", **aviso))
numero = nota("Ana")
prueba("y se muestra", numero is not None)
bus.orden(f"act {numero} a0")
bus.orden(f"reply {numero} voy")
bus.orden(f"close {numero}")
prueba("su acción vuelve al teléfono", tel.paquete("notification.action", desde, key="n1", action="Marcar leído") is not None)
prueba("la respuesta también", tel.paquete("notification.reply", desde, requestReplyId="r1", message="voy") is not None)
prueba("cerrarlo lo descarta en el teléfono", tel.paquete("notification.request", desde, cancel="n1") is not None)
cara = subprocess.run(["magick", "-size", "120x90", "plasma:", "jpg:-"], capture_output=True).stdout
falsa, desde_p = clave(b"otra cosa"), pc.cinta.marca()
tel.manda("aesy.picture", of="notice", key=clave(cara), data=base64.b64encode(cara).decode())
prueba("una imagen que nadie pidió se tira", pc.evento(desde_p, 0.3, event="picture") is None)
for ident, llave in (("f1", clave(cara)), ("f2", falsa)):
    tel.manda("notification", id=ident, appName="Mensajes", title=f"Con cara {ident}", text="x", aesyPhoto=llave)
    nota(f"Con cara {ident}")
    tel.manda("aesy.picture", of="notice", key=llave, data=base64.b64encode(cara).decode())
    if ident == "f1":
        prueba("la cara de un aviso se pide sola y la notificación se actualiza", bus.cinta.espera(lambda l: "Con cara f1" in l and "[imagen 24300]" in l) is not None)
prueba("LI-1: una imagen que no es la de su clave se tira", pc.evento(desde_p, 0.4, event="picture", key=falsa) is None)
otra_cara = subprocess.run(["magick", "-size", "100x100", "plasma:red-blue", "jpg:-"], capture_output=True).stdout
tel.manda("notification", id="f2", appName="Mensajes", title="Con cara f2", text="x", silent=True, aesyPhoto=clave(otra_cara))
tel.manda("aesy.picture", of="notice", key=clave(otra_cara), data=base64.b64encode(otra_cara).decode())
prueba("una cara que llega después actualiza el cartel que está a la vista", bus.cinta.espera(lambda l: "Con cara f2" in l and "[imagen 27648]" in l) is not None)
tel.manda("notification", id="n2", appName="Sistema", title="Callado", text="x", silent=True)
prueba("uno silencioso no salta", nota("Callado", plazo=0.4) is None)
tel.manda("notification", id="n3", appName="Mensajes", title="Beto", text="x")
numero = nota("Beto")
tel.manda("notification", id="n3", isCancel=True)
prueba("si se quita en el teléfono se cierra acá", bus.cinta.espera(f"notify_close {numero}") is not None)
tel.manda("battery", currentCharge=10, isCharging=False, thresholdEvent=1)
tel.manda("battery", currentCharge=9, isCharging=False, thresholdEvent=1)
prueba("batería baja avisa una vez", nota("Batería baja") is not None and nota("9 %", plazo=0.4) is None)

# Archivo recibido.
pc.pedir("allow", feature="files", on=True)
tel.pedir("allow", feature="files", on=True)
with open(f"{tmp}/a ñ.txt", "w") as f:
    f.write("hola")
tel.pedir("file", paths=[f"{tmp}/a ñ.txt"])
archivo = nota("Archivo recibido")
carpeta = json.loads(pc.evento(event="folder")[1])["path"]
prueba("el servicio guarda en la que eligió la persona, y lo dice", carpeta == f"{tmp}/a/bajadas" and os.path.isfile(f"{carpeta}/a ñ.txt"))
bus.orden(f"act {archivo} show")
prueba("mostrar un archivo recibido en su carpeta", bus.cinta.espera(lambda l: l.startswith("ShowItems file://") and l.endswith("/a%20%C3%B1.txt")) is not None)

# Cada servicio se cae y vuelve. Con uno caído, los otros siguen.
comp.apagar()
desde = sonido.cinta.marca()
tel.manda("systemvolume.request", name="speakers", volume=30000)
prueba("sin compositor, el volumen sigue", sonido.cinta.espera("volume speakers 30000", desde) is not None)
sonido.apagar()
bus.apagar()
for ruta in (f"{tmp}/a/wayland-0", f"{tmp}/a/wayland-0.lock"):
    if os.path.exists(ruta):
        os.unlink(ruta)
for servicio in (comp, sonido, bus):
    servicio.prender()
prueba("vuelve el compositor", llega_al_compositor(8))
desde_s, desde_b = sonido.cinta.marca(), bus.cinta.marca()
fin, volvio = time.time() + 8, False
while time.time() < fin and not volvio:
    tel.manda("systemvolume.request", name="speakers", volume=20000)
    volvio = sonido.cinta.espera("volume speakers 20000", desde_s, 0.3) is not None
prueba("vuelve el sonido", volvio)
tel.manda("ping", message="otra vez")
prueba("vuelven las notificaciones", nota("otra vez", desde_b, 8) is not None)

# PA-1: emparejar desde la notificación.
novedades = pc.cinta.marca()
comp.orden("copy antes de irse")
prueba("antes de cortar se guardaba", historial(pc.evento(novedades, event="clips"))[:1] == [("antes de irse", False)])
novedades = pc.cinta.marca()
suelta("cortar en medio de un arrastre suelta el botón", lambda: pc.pedir("reject"))
tel.evento(event="pairing", how="Rejected", plazo=1)
prueba("PO-1: sin nadie emparejado no queda historial", pc.evento(novedades, event="clips", clips=[]) is not None)
fin = time.time() + 8
while time.time() < fin and not tel.pedir("pair")["ok"]:
    time.sleep(0.2)
hallada = bus.cinta.espera(lambda l: l.startswith("notify ") and "quiere emparejarse" in l, plazo=5)
codigo = hallada and re.search(r"\b[0-9A-F]{8}\b", hallada[1])
suyo = tel.cinta.espera(lambda l: '"asking"' in l and codigo and codigo[0] in l) if codigo else None
prueba("PA-1: el pedido muestra el mismo código en los dos lados", suyo is not None, hallada)
if codigo:
    bus.orden(f"act {hallada[1].split()[1]} accept")
    tel.pedir("confirm", code=codigo[0])
    prueba("PA-1: aceptar desde la notificación empareja", tel.cinta.espera(lambda l: '"pairing"' in l and "aired" in l) is not None)

# LI-3: después de emparejar de nuevo la cuenta empieza en cero.
desde = bus.cinta.marca()
time.sleep(0.3)
for i in range(60):
    tel.manda("ping", message=f"molesto {i}")
time.sleep(0.5)
saltaron = sum("molesto" in l for _, l in bus.cinta.lineas[desde:])
prueba("LI-3: un equipo no puede tapar la pantalla", 0 < saltaron <= 20, f"saltaron {saltaron}")

resta = cambio_bateria + 33 - time.time()
prueba("el cambio de batería de la PC llega solo", tel.paquete("battery", plazo=max(resta, 1), currentCharge=45) is not None)

for p in (comp.p, comp_tel.p, bus.p, sonido.p, dbus):
    p.kill()
sys.exit(1 if fallas else 0)
