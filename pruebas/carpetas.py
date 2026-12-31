"""Lo que se le pide a un equipo que comparte carpetas y lo que tiene que contestar. Lo llama `carpetas.sh`."""
import json, os, shutil, socket, stat, sys, time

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

    def carpeta(self, ruta, orden="list", segundos=5):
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
prueba("CA-4: ni por el enlace, ni la tubería, ni una carpeta como archivo",
       all(uno.carpeta(["Fotos", r], "take") == {"path": ["Fotos", r], "why": "gone"} for r in ["enlace.txt", "tubo", "día 1", "no-existe"]))
# `core` no deja salir estos pedidos: se comprueba que la orden misma se rechaza.
for r in [["Fotos", ".."], ["Fotos", ".env"], ["Fotos", ".git", "config"], ["Fotos", "../privado/clave"], ["..", "privado"]]:
    uno.dice.clear()
    uno.paquete("aesy.folder.request", {"take": r})
    prueba(f"CA-3: no se puede ni pedir {'/'.join(r)}", uno.espera(lambda e: "ok" in e) == {"ok": False, "why": "bad"})

uno.paquete("aesy.folder.request", {"take": ["Fotos", "grande"]})
prueba("bajar un archivo", uno.fin("grande") == ("done", None) and open(f"{bajadas}/grande", "rb").read() == open(f"{fotos}/grande", "rb").read())
uno.paquete("aesy.folder.request", {"take": ["Fotos", "día 1", "b.txt"]})
prueba("bajar uno de más adentro", uno.fin("b.txt") == ("done", None) and open(f"{bajadas}/b.txt").read() == "dos")
uno.paquete("aesy.folder.request", {"take": ["Fotos", "vacío"]})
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
uno.paquete("aesy.folder.request", {"take": ["Fotos", "enorme"]})
uno.espera(lambda e: e.get("event") == "transfer" and e["name"] == "enorme" and e["done"] > 0)
dos.permite("browse", False)
prueba("CA-1: apagarlo corta lo que se está bajando", (uno.fin("enorme") or [""])[0] == "failed" and not os.path.exists(f"{bajadas}/enorme"))
dos.permite("browse", True)
uno.paquete("aesy.folder.request", {"take": ["Fotos", "enorme"]})
uno.paquete("aesy.folder.request", {"take": ["Fotos", "vacío"]})
uno.espera(lambda e: e.get("event") == "transfer" and e["name"] == "enorme" and e["done"] > 0)
comparte()
uno.manda({"do": "cancel", "id": uno.otro})
prueba("CA-2: lo que esperaba turno no sale si dejó de compartirse",
       uno.espera(lambda e: e.get("event") == "packet" and e["packet"].get("body") == {"path": ["Fotos", "vacío"], "why": "gone"}) is not None)
comparte(fotos)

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
    prueba(f"RE-1: {quien} no registró nombres", not any(n in registro for n in ["Fotos", "a.txt", "grande", "privado", "enorme"]))
sys.exit(fallas)
