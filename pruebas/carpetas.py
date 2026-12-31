"""Lo que se le pide a un equipo que comparte carpetas y lo que tiene que contestar. Lo llama `carpetas.sh`."""
import hashlib, json, os, shutil, socket, stat, sys, time

tmp = sys.argv[1]
fallas = 0


class Servicio:
    def __init__(self, quien):
        self.s = socket.socket(socket.AF_UNIX)
        self.s.connect(f"{tmp}/{quien}/aesy.sock")
        self.resto = b""
        self.dice = []
        self.manda({"do": "watch"})
        self.espera(lambda e: e.get("event") == "devices")
        self.otro = next(d["id"] for e in self.dice if e.get("event") == "devices" for d in e["devices"])

    def manda(self, orden):
        self.s.sendall(json.dumps(orden).encode() + b"\n")

    def espera(self, cumple, segundos=5):
        """Lo primero que cumpla, de lo que ya llegó o de lo que llegue. Lo anterior se olvida."""
        fin = time.monotonic() + segundos
        while True:
            for i, e in enumerate(self.dice):
                if cumple(e):
                    if e.get("event") != "devices":
                        self.dice = self.dice[i + 1:]
                    return e
            falta = fin - time.monotonic()
            if falta <= 0:
                return None
            self.s.settimeout(falta)
            try:
                llegó = self.s.recv(1 << 20)
            except TimeoutError:
                return None
            *líneas, self.resto = (self.resto + llegó).split(b"\n")
            self.dice += [json.loads(l) for l in líneas]

    def paquete(self, tipo, cuerpo):
        self.manda({"do": "send", "id": self.otro, "packet": {"type": tipo, "body": cuerpo}})

    def pide(self, ruta, *nombres):
        self.paquete("aesy.folder.request", {"take": ruta, "names": list(nombres)})

    def carpeta(self, ruta, orden="list", segundos=5):
        if orden == "take":
            self.pide(ruta[:-1], ruta[-1])
        else:
            self.paquete("aesy.folder.request", {orden: ruta})
        e = self.espera(lambda e: e.get("event") == "packet" and e["packet"]["type"] == "aesy.folder" and e["packet"]["body"]["path"] == ruta, segundos)
        return e and e["packet"]["body"]

    def fin(self, nombre, segundos=20):
        e = self.espera(lambda e: e.get("event") == "transfer" and e["name"] == nombre and e["state"] != "active", segundos)
        return e and (e["state"], e.get("why"))

    def permite(self, función, on):
        self.manda({"do": "allow", "id": self.otro, "feature": función, "on": on})
        time.sleep(0.15)


def prueba(que, bien):
    global fallas
    print(("OK    " if bien else "FALLA ") + que, flush=True)
    fallas += not bien


def comparte(*rutas):
    with open(f"{tmp}/b/config/aesy/compartidas", "w") as f:
        f.write("".join(r + "\n" for r in rutas))


def nombres(cuerpo):
    return cuerpo and [e["name"] for e in cuerpo.get("entries", [])]


uno, dos = Servicio("a"), Servicio("b")
fotos, bajadas = f"{tmp}/b/cosas/Fotos", f"{tmp}/a/bajadas"
comparte(fotos)
prueba("CA-1: con archivos permitidos no alcanza para mirar", uno.carpeta([], segundos=1) is None)
prueba("CA-1: quien comparte ve que se bloqueó", dos.espera(lambda e: e.get("event") == "blocked" and e["feature"] == "browse") is not None)
dos.permite("browse", True)

comparte()
prueba("CA-1: sin ninguna elegida no se ve nada", nombres(uno.carpeta([])) == [])
comparte(fotos, f"{tmp}/b", "/", "/etc", tmp, f"{tmp}/fuera", f"{tmp}/b/.oculta", f"{tmp}/b/no-existe", f"{tmp}/b/privado/clave")
prueba("CA-2: de todo eso, solo se comparte la que se puede", nombres(uno.carpeta([])) == ["Fotos"])
comparte(f"{tmp}/b/atajo", f"{tmp}/b/privado")
os.symlink(f"{tmp}/fuera", f"{tmp}/b/salida")
prueba("CA-2: un enlace elegido se juzga por adonde lleva", nombres(uno.carpeta([])) == ["atajo", "privado"])
comparte(f"{tmp}/b/salida")
prueba("CA-2: y no sirve para salir de la carpeta personal", nombres(uno.carpeta([])) == [] and uno.carpeta(["salida"]) == {"path": ["salida"], "why": "gone"})

comparte(fotos)
lista = uno.carpeta(["Fotos"])
prueba("CA-3 CA-4: ni ocultos, ni enlaces, ni tuberías; carpetas primero y archivos por fecha",
       nombres(lista)[:1] == ["día 1"] and sorted(nombres(lista)) == sorted(["día 1", "grande", "vacío", "a.txt"]) and nombres(lista)[-1] == "a.txt")
prueba("los tamaños y las fechas son los de verdad", {e["name"]: e.get("size") for e in lista["entries"]} == {"día 1": None, "grande": 30 << 20, "vacío": 0, "a.txt": 3})
prueba("adentro de otra carpeta", nombres(uno.carpeta(["Fotos", "día 1"])) == ["b.txt"])
time.sleep(1.1)  # LI-1: ocho por segundo.
nada = [["privado"], ["Fotos", "enlace"], ["Fotos", "a.txt"], ["Fotos", "no-existe"]]
prueba("CA-4: lo que no se comparte y lo que no existe se contestan igual", all(uno.carpeta(r) == {"path": r, "why": "gone"} for r in nada))
prueba("CA-4: ni por el enlace, ni la tubería, ni algo que no está",
       all(uno.carpeta(["Fotos", r], "take") == {"path": ["Fotos", r], "why": "gone"} for r in ["enlace.txt", "tubo", "enlace", "no-existe"]))
# `core` no deja salir estos pedidos: se comprueba que la orden misma se rechaza.
for r in [["Fotos", ".."], ["Fotos", ".env"], ["Fotos", ".git", "config"], ["Fotos", "../privado/clave"], ["..", "privado"]]:
    uno.dice.clear()
    uno.pide(r[:-1], r[-1])
    prueba(f"CA-3: no se puede ni pedir {'/'.join(r)}", uno.espera(lambda e: "ok" in e) == {"ok": False, "why": "bad"})

uno.pide(["Fotos"], "grande")
prueba("bajar un archivo", uno.fin("grande") == ("done", None) and open(f"{bajadas}/grande", "rb").read() == open(f"{fotos}/grande", "rb").read())
uno.pide(["Fotos", "día 1"], "b.txt")
prueba("bajar uno de más adentro", uno.fin("b.txt") == ("done", None) and open(f"{bajadas}/b.txt").read() == "dos")
uno.pide(["Fotos"], "vacío")
prueba("bajar uno vacío", uno.fin("vacío") == ("done", None))

os.makedirs(f"{tmp}/a/origen/viaje/.git")
for ruta, texto in [("a.txt", "otro"), ("viaje/c.txt", "tres"), ("viaje/.git/config", "no"), (".perfil", "no")]:
    with open(f"{tmp}/a/origen/{ruta}", "w") as f:
        f.write(texto)


def deja(ruta, *paths):
    uno.dice.clear()
    uno.manda({"do": "file", "id": uno.otro, "into": ruta, "paths": [f"{tmp}/a/origen/{p}" for p in paths]})


deja(["Fotos", "día 1"], "a.txt")
prueba("CA-5: dejar uno en la carpeta que se mira", uno.fin("a.txt") == ("done", None) and open(f"{fotos}/día 1/a.txt").read() == "otro")
prueba("CA-5: quien recibe ve la ruta de verdad", (dos.espera(lambda e: e.get("event") == "transfer" and e["name"] == "a.txt" and e["state"] == "done") or {}).get("path") == f"{fotos}/día 1/a.txt")
deja(["Fotos"], "a.txt")
prueba("CA-5: no pisa ni nace ejecutable", uno.fin("a.txt") == ("done", None) and open(f"{fotos}/a.txt").read() == "uno" and open(f"{fotos}/a (1).txt").read() == "otro"
       and stat.S_IMODE(os.stat(f"{fotos}/a (1).txt").st_mode) == 0o600)
deja(["Fotos"], "viaje")
prueba("CA-5: una carpeta entera, sin lo oculto", uno.fin("c.txt") == ("done", None) and (time.sleep(0.3) or os.listdir(f"{fotos}/viaje") == ["c.txt"]))
deja(["Fotos"], ".perfil")
time.sleep(0.5)  # `core` lo tira sin contestar: quien manda recién se rinde a los 10 s.
uno.manda({"do": "cancel", "id": uno.otro})
prueba("CA-5: uno oculto no entra", not os.path.exists(f"{fotos}/.perfil"))
antes = sorted(os.listdir(f"{tmp}/b/bajadas"))
for ruta in [["Fotos", "no-existe"], ["Fotos", "enlace"], ["privado"]]:
    dos.espera(lambda e: False, 0.1)
    dos.dice.clear()
    deja(ruta, "a.txt")
    prueba(f"CA-5: {'/'.join(ruta)} no recibe", dos.fin("a.txt") == ("failed", "io"))
    uno.manda({"do": "cancel", "id": uno.otro})
    uno.fin("a.txt")
prueba("CA-5: si la carpeta no está o no se comparte, no cae en otra", sorted(os.listdir(f"{tmp}/b/bajadas")) == antes and os.listdir(f"{tmp}/b/privado") == ["clave"])

# Cambiar la carpeta por un enlace mientras se está escribiendo en ella.
with open(f"{tmp}/a/origen/lento", "wb") as f:
    f.truncate(600 << 20)
deja(["Fotos", "día 1"], "lento")
while not any(n.endswith(".part") for n in os.listdir(f"{fotos}/día 1")):
    time.sleep(0.001)
os.rename(f"{fotos}/día 1", f"{fotos}/movida")
os.symlink(f"{tmp}/fuera", f"{fotos}/día 1")
uno.fin("lento", 60)
prueba("CA-4: cambiarla por un enlace a mitad de camino no lleva a otro lado", os.listdir(f"{tmp}/fuera") == ["clave"] and os.path.getsize(f"{fotos}/movida/lento") == 600 << 20)
os.remove(f"{fotos}/movida/lento")

with open(f"{fotos}/enorme", "wb") as f:
    f.truncate(2 << 30)
uno.pide(["Fotos"], "enorme")
uno.espera(lambda e: e.get("event") == "transfer" and e["name"] == "enorme" and e["done"] > 0)
dos.permite("browse", False)
prueba("CA-1: apagarlo corta lo que se está bajando", (uno.fin("enorme") or [""])[0] == "failed" and not os.path.exists(f"{bajadas}/enorme"))
dos.permite("browse", True)
uno.pide(["Fotos"], "enorme")
uno.pide(["Fotos"], "vacío")
en_curso = uno.espera(lambda e: e.get("event") == "transfer" and e["name"] == "enorme" and e["done"] > 0)
comparte()
uno.manda({"do": "cancel", "transfer": en_curso["no"]})
prueba("CA-2: lo que esperaba turno no sale si dejó de compartirse",
       uno.espera(lambda e: e.get("event") == "packet" and e["packet"].get("body") == {"path": ["Fotos", "vacío"], "why": "gone"}) is not None)
comparte(fotos)
os.remove(f"{fotos}/enorme")



def escribe(ruta, texto="x", tamaño=None):
    os.makedirs(os.path.dirname(ruta), exist_ok=True)
    with open(ruta, "w") as f:
        f.write(texto)
        if tamaño:
            f.truncate(tamaño)


def árbol(raíz):
    """Lo que tiene que llegar: archivos comunes que no sean ocultos ni estén dentro de algo oculto."""
    todo = {}
    for dir, carpetas, archivos in os.walk(raíz):
        carpetas[:] = [c for c in carpetas if not c.startswith(".")]
        for a in archivos:
            ruta = f"{dir}/{a}"
            if not a.startswith(".") and stat.S_ISREG(os.lstat(ruta).st_mode) and os.access(ruta, os.R_OK):
                with open(ruta, "rb") as f:
                    # Por bloques: un árbol con archivos grandes no entra en memoria.
                    todo[os.path.relpath(ruta, raíz)] = hashlib.file_digest(f, "sha256").digest()
    return todo


def llega(destino, esperado, segundos=30):
    fin = time.monotonic() + segundos
    while time.monotonic() < fin:
        if os.path.isdir(destino) and árbol(destino) == esperado:
            return True
        time.sleep(0.1)
    return False


def avisos(segundos=1):
    """Los `aesy.folder` con `why` que llegaron, juntando un rato."""
    uno.espera(lambda e: False, segundos)
    return [e["packet"]["body"] for e in uno.dice if e.get("event") == "packet" and "why" in e["packet"]["body"]]


def limpia():
    uno.espera(lambda e: False, 0.5)
    dos.espera(lambda e: False, 0.1)
    uno.dice.clear()
    dos.dice.clear()
    shutil.rmtree(bajadas)
    os.mkdir(bajadas)


limpia()
viaje = f"{fotos}/Viaje"
for ruta in ["a.txt", "sub/b.txt", "sub/más/c.txt", ".oculto", ".git/config", "sub/.env"]:
    escribe(f"{viaje}/{ruta}", ruta)
escribe(f"{viaje}/sub/nada", "")
os.makedirs(f"{viaje}/sin nada")
os.symlink(f"{tmp}/b/privado", f"{viaje}/enlace")
os.symlink(f"{tmp}/b/privado/clave", f"{viaje}/sub/enlace.txt")
os.mkfifo(f"{viaje}/sub/tubo")
uno.pide(["Fotos"], "Viaje")
prueba("CA-4 CA-6: una carpeta entera, con su árbol", llega(f"{bajadas}/Viaje", árbol(viaje)) and os.listdir(bajadas) == ["Viaje"])
prueba("CA-3 CA-4 CA-5: sin lo oculto, sin enlaces, sin tubos y sin carpetas vacías",
       sorted(os.listdir(f"{bajadas}/Viaje")) == ["a.txt", "sub"] and sorted(os.listdir(f"{bajadas}/Viaje/sub")) == ["b.txt", "más", "nada"] and avisos() == [])

limpia()
uno.pide(["Fotos"], "a.txt", "Viaje", "vacío")
prueba("CA-6: varias cosas de una", llega(f"{bajadas}/Viaje", árbol(viaje)) and uno.fin("vacío") == ("done", None) and sorted(os.listdir(bajadas)) == ["Viaje", "a.txt", "vacío"])

limpia()
uno.pide([], "Fotos")
prueba("CA-6: una compartida entera", llega(f"{bajadas}/Fotos", árbol(fotos), 60) and os.listdir(bajadas) == ["Fotos"])

limpia()
muchos = [f"n{i:03}" for i in range(200)]
for n in muchos:
    escribe(f"{fotos}/sueltos/{n}", n)
uno.pide(["Fotos", "sueltos"], *muchos)
prueba("CA-6: doscientos nombres de una", llega(bajadas, árbol(f"{fotos}/sueltos")) and avisos() == [])

limpia()
cambia = f"{fotos}/Cambia"
escribe(f"{cambia}/0", "", 300 << 20)
escribe(f"{cambia}/sub/clave", "de la carpeta")
uno.pide(["Fotos"], "Cambia")
uno.espera(lambda e: e.get("event") == "transfer" and e["name"] == "0" and e["done"] > 0, 20)
os.rename(f"{cambia}/sub", f"{fotos}/sub aparte")
os.symlink(f"{tmp}/b/privado", f"{cambia}/sub")
uno.fin("0", 60)
prueba("CA-4: una subcarpeta cambiada por un enlace a mitad de camino no sale", avisos() == [{"path": ["Fotos", "Cambia"], "why": "gone"}] and os.listdir(f"{bajadas}/Cambia") == ["0"])

largo = f"{fotos}/Largo"
escribe(f"{largo}/0", "", 2 << 30)
for n in ["1", "2", "sub/3"]:
    escribe(f"{largo}/{n}")
escribe(f"{tmp}/b/propio", "de Dos")


def empieza():
    limpia()
    uno.pide(["Fotos"], "Largo")
    return uno.espera(lambda e: e.get("event") == "transfer" and e["name"] == "0" and e["done"] > 0, 20)


def nada_más():
    time.sleep(1)
    return not os.path.exists(f"{bajadas}/Largo") or os.listdir(f"{bajadas}/Largo") == []


# La prueba corre como root de su espacio de usuarios y lee hasta un 000: lo que falla adentro es lo que desaparece.


empieza()
dos.manda({"do": "file", "id": dos.otro, "paths": [f"{tmp}/b/propio"]})
time.sleep(0.2)
uno.paquete("aesy.folder.request", {"stop": True})
prueba("CA-6: `stop` corta el árbol a mitad de camino", (uno.fin("0") or [""])[0] == "failed")
for _ in range(100):
    if os.path.exists(f"{bajadas}/propio"):
        break
    time.sleep(0.1)
prueba("CA-6: `stop` no toca lo que manda la persona de ese lado", os.path.exists(f"{bajadas}/propio"))
prueba("CA-6: y no llega nada más", nada_más() and avisos() == [])

empieza()
uno.manda({"do": "cancel", "id": uno.otro})
prueba("CA-6: cancelar todo desde quien pidió corta la carpeta entera, no solo el archivo en curso", (uno.fin("0") or [""])[0] == "failed" and nada_más())

en_curso = empieza()
comparte()
uno.manda({"do": "cancel", "transfer": en_curso["no"]})
prueba("CA-2: dejar de compartir a mitad de un árbol avisa una vez y no sale nada más", avisos(2) == [{"path": ["Fotos", "Largo"], "why": "gone"}] and nada_más())
comparte(fotos)

empieza()
dos.permite("browse", False)
prueba("CA-1: apagar el permiso corta la carpeta a medio mandar", (uno.fin("0") or [""])[0] == "failed" and nada_más())
dos.permite("browse", True)

limpia()
rotas = f"{fotos}/Rotas"
escribe(f"{rotas}/0", "", 300 << 20)
for n in ["a", "b", "c", "sub/d"]:
    escribe(f"{rotas}/{n}", n)
uno.pide(["Fotos"], "Rotas")
uno.espera(lambda e: e.get("event") == "transfer" and e["name"] == "0" and e["done"] > 0, 20)
os.remove(f"{rotas}/a")
os.remove(f"{rotas}/b")
shutil.rmtree(f"{rotas}/sub")
dichos = avisos(5)
prueba("CA-6: varias cosas de adentro fallan, un solo aviso y el resto llega",
       dichos == [{"path": ["Fotos", "Rotas"], "why": "gone"}] and sorted(os.listdir(f"{bajadas}/Rotas")) == ["0", "c"])

shutil.rmtree(largo)

limpia()
escribe(f"{fotos}/tapón", "", 300 << 20)
uno.pide(["Fotos"], "tapón")
uno.pide(["Fotos"], "no-está")
uno.pide(["Fotos"], "no-está")
uno.fin("tapón", 60)
prueba("CA-6: lo mismo pedido dos veces se avisa las dos", avisos(2) == [{"path": ["Fotos", "no-está"], "why": "gone"}] * 2)
os.remove(f"{fotos}/tapón")


# La cola frenada por un archivo grande: lo propio pasa adelante, y lo que pesa demasiado no entra.
limpia()
escribe(f"{fotos}/tapón", "", 1 << 30)
escribe(f"{fotos}/después", "", 600 << 20)
uno.pide(["Fotos"], "tapón", "después")
uno.espera(lambda e: e.get("event") == "transfer" and e["name"] == "tapón" and e["done"] > 0, 20)
dos.manda({"do": "file", "id": dos.otro, "paths": [f"{tmp}/b/propio"]})
primero = uno.espera(lambda e: e.get("event") == "transfer" and e["name"] in ("propio", "después"), 60)
prueba("CA-6: lo que manda la persona va antes que lo que el otro tiene en espera", primero is not None and primero["name"] == "propio")
uno.paquete("aesy.folder.request", {"stop": True})
limpia()
uno.pide(["Fotos"], "tapón")
uno.espera(lambda e: e.get("event") == "transfer" and e["name"] == "tapón" and e["done"] > 0, 20)
honda = ["Fotos"] + [c * 200 for c in "abcdefghijklmno"]
# Cada uno guarda dos veces sus 3 KiB de ruta: en 4 MiB no entran ni mil.
uno.pide(honda, *[f"n{i:03}" for i in range(1000)])
# Los que no entran se dicen en el acto; los que entraron fallan después, cuando les toca, porque la ruta no existe.
llenos = sum(d["why"] == "busy" for d in avisos(3))
prueba("LI-1: con rutas enormes el cupo es de bytes y lo que no entra se dice", 0 < llenos < 1000)
uno.paquete("aesy.folder.request", {"stop": True})
os.remove(f"{fotos}/tapón")
os.remove(f"{fotos}/después")


def cpu():
    """Segundos de procesador que lleva gastados el daemon de Dos."""
    with open(f"/proc/{sys.argv[2]}/stat") as f:
        campos = f.read().rsplit(")", 1)[1].split()
    return (int(campos[11]) + int(campos[12])) / os.sysconf("SC_CLK_TCK")


ancha = f"{fotos}/Ancha"
for i in range(10000):
    escribe(f"{ancha}/{i:05}", "")
escribe(f"{ancha}/00000", "", 1 << 30)
gastado = []
# Alguno de estos `stop` llega mientras se abre la carpeta y deja la cola vacía antes del primer archivo.
for demora in [0.001, 0.005, 0.02]:
    uno.pide(["Fotos"], "Ancha")
    time.sleep(demora)
    uno.paquete("aesy.folder.request", {"stop": True})
    time.sleep(1.5)
    antes = cpu()
    time.sleep(1)
    gastado.append(cpu() - antes)
prueba("CA-6: después de `stop` el daemon queda quieto", max(gastado) < 0.3)
shutil.rmtree(ancha)

os.makedirs(f"{fotos}/muchas")
for i in range(1500):
    with open(f"{fotos}/muchas/{i:04}", "w"):
        pass
    os.utime(f"{fotos}/muchas/{i:04}", (1e9 + i, 1e9 + i))
muchas = uno.carpeta(["Fotos", "muchas"])
prueba("CA-6: mil como mucho, y son los más nuevos", muchas["cut"] and nombres(muchas) == [f"{i:04}" for i in range(1499, 499, -1)])
uno.dice.clear()
time.sleep(1.1)
for _ in range(40):
    uno.paquete("aesy.folder.request", {"list": ["Fotos", "muchas"]})
time.sleep(1)
uno.espera(lambda e: False, 0.5)
dadas = [e["packet"]["body"] for e in uno.dice if e.get("event") == "packet"]
prueba("LI-1: más de ocho listas por segundo se contestan con ocupado", len(dadas) == 40 and 8 <= sum("entries" in d for d in dadas) <= 16 and any(d.get("why") == "busy" for d in dadas))
dos.manda({"do": "watch"})
prueba("la ventana sabe qué se comparte", (dos.espera(lambda e: e.get("event") == "shares") or {}).get("shares") is not None)
time.sleep(1.1)
prueba("los dos siguen vivos", "muchas" in nombres(uno.carpeta(["Fotos"])))
for quien in "ab":
    registro = open(f"{tmp}/{quien}.log").read()
    prueba(f"RE-1: {quien} no registró nombres", not any(n in registro for n in ["Fotos", "a.txt", "grande", "privado", "enorme", "Viaje", "Rotas"]))
sys.exit(fallas)
