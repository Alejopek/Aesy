#!/usr/bin/env python3
"""Daemon de mentira para dibujar cada pantalla de la ventana. Uso: daemon.py SOCKET ESCENA [DESTINO]
Anota en DESTINO lo que la ventana le pide."""
import base64, hashlib, json, subprocess, socket, sys

ALL = ["battery", "ping", "find", "text", "files", "clipboard", "notifications", "input", "media", "volume", "theme", "browse"]
PHONE = {"id": "a" * 32, "name": "Redmi Note 13", "kind": "phone", "paired": True, "online": True, "impostor": False, "allowed": ALL}
LAPTOP = {"id": "b" * 32, "name": "thinkpad", "kind": "laptop", "paired": True, "online": False, "impostor": False, "allowed": ALL[:4]}
NEAR = {"id": "c" * 32, "name": "Pixel 9", "kind": "phone", "paired": False, "online": True, "impostor": False, "allowed": []}


def devices(*items):
    return {"event": "devices", "devices": list(items)}


def packet(kind, **body):
    return {"event": "packet", "id": PHONE["id"], "packet": {"type": "kdeconnect." + kind, "body": body}}


def transfer(no, name, done, total, state, incoming=False, **more):
    return {"event": "transfer", "no": no, "id": PHONE["id"], "name": name, "incoming": incoming, "done": done,
            "total": total, "left": 0, "state": state, **more}


HOSTS = {"event": "hosts", "hosts": ["192.168.1.77"]}
FOLDER = {"event": "folder", "path": "/home/ana/Descargas"}
TAILNET = {"event": "tailnet", "on": True, "peers": [{"name": "redmi-note-13", "kind": "phone", "ip": "100.101.7.20", "online": True},
                                                     {"name": "vps", "kind": "desktop", "ip": "100.88.3.4", "online": False}]}
BATTERY = packet("battery", currentCharge=82, isCharging=False, thresholdEvent=0)
NOTICES = [
    packet("notification", id="n1", appName="Mensajes", title="Lu", text="¿Llegás a las ocho o te guardamos un plato?", time="1767060000000",
           isClearable=True, silent=False, requestReplyId="r1", actions=["Marcar como leído"]),
    packet("notification", id="n2", appName="Correo", title="Tu pedido está en camino", text="Llega mañana entre las 9 y las 13. Podés seguirlo desde la app.",
           time="1767060000000", isClearable=True, silent=False),
]
APPS = [("Mensajes", 7), ("Correo", 5), ("Banco", 1), ("Calendario", 2), ("Fotos", 1), ("Mapas", 1), ("Reloj", 1)]
MANY = [packet("notification", id=f"{app}{i}", appName=app, title=f"{app} {i}", text="Un aviso con un texto bastante largo, de esos que en una ventana angosta no entran en un solo renglón.",
               time="1767060000000", isClearable=app != "Reloj", silent=True, **({"requestReplyId": f"r{i}"} if app == "Mensajes" else {}))
        for app, count in reversed(APPS) for i in range(count)]
MEDIA = [packet("mpris", playerList=["Spotify"], supportAlbumArtPayload=False),
         packet("mpris", player="Spotify", title="La grasa de las capitales", artist="Serú Girán", album="", isPlaying=True, canPause=True, canPlay=True,
                canGoNext=True, canGoPrevious=True, canSeek=True, pos=74000, length=272000, volume=60)]


def picture(kind, *args):
    """Una imagen inventada con ImageMagick, y su clave."""
    data = subprocess.run(["magick", *args, "jpg:-"], capture_output=True, check=True).stdout
    key = hashlib.sha256(data).digest()[:16].hex()
    PICTURES[key] = {"event": "picture", "id": PHONE["id"], "of": kind, "key": key, "data": base64.b64encode(data).decode()}
    return key


PICTURES = {}


def with_pictures():
    cover = picture("player", "-size", "320x320", "gradient:#ff2d78-#2438ff", "-fill", "#ffe14d", "-draw", "circle 160,150 160,70", "-fill", "#0b1030", "-draw", "rectangle 0,220 320,320")
    face = picture("notice", "-size", "128x128", "radial-gradient:#ffd9a0-#7a3b1d")
    badge = picture("notice", "-size", "96x96", "xc:#1fae54", "-fill", "white", "-draw", "circle 48,48 48,24")
    shot = picture("notice", "-size", "320x200", "gradient:#8fd3ff-#2f7d4a")
    return [devices(PHONE, LAPTOP), BATTERY, packet("mpris", playerList=["Spotify", "Zen"]),
            packet("mpris", player="Spotify", title="La grasa de las capitales 🔥", artist="Serú Girán", isPlaying=True, canPause=True, canPlay=True, canGoNext=True,
                   canGoPrevious=True, canSeek=True, pos=74000, length=272000, volume=60, aesyArt=cover),
            NOTICES[1],
            packet("notification", id="w1", appName="WhatsApp", title="Lu ❤️", text="Mirá esto 🌄 ¡qué lindo quedó el viaje! 🇦🇷👨‍👩‍👧 Nos vemos a las 8️⃣ en lo de siempre, y si llegás antes avisame 👍🏽\n\nPasame las fotos 📸📸", time="1767060000000", isClearable=True, requestReplyId="r1",
                   aesyBadge=badge, aesyPhoto=face, aesyPicture=shot)]


def showcase():
    """La de las capturas del README: gente, temas y mensajes inventados."""
    def note(key, app, title, text, tile, face=None, **more):
        extra = {"aesyPhoto": face} if face else {}
        return packet("notification", id=key, appName=app, title=title, text=text, time="1798640400000", isClearable=True, silent=False,
                      aesyBadge=picture("notice", "-size", "96x96", f"xc:{tile[0]}", "-fill", "white", "-draw", tile[1]), **extra, **more)
    cover = picture("player", "-size", "320x320", "gradient:#f7a072-#3d2c8d", "-fill", "#ffe9b8", "-draw", "circle 214,128 214,78",
                    "-fill", "#5b3fa0", "-draw", "polygon 0,230 90,140 170,215 250,160 320,220 320,320 0,320",
                    "-fill", "#1d1447", "-draw", "polygon 0,280 120,215 220,275 320,235 320,320 0,320")
    face = picture("notice", "-size", "128x128", "gradient:#ffcf9f-#e2725b", "-fill", "#4a2545", "-draw", "circle 64,52 64,28", "-draw", "ellipse 64,128 44,46 0,360")
    return [devices({**PHONE, "name": "Pixel 9"}, {**LAPTOP, "name": "Laptop", "online": True}), BATTERY,
            packet("mpris", playerList=["Music"]),
            packet("mpris", player="Music", title="Harbour Lights", artist="Paper Boats", album="", isPlaying=True, canPause=True, canPlay=True, canGoNext=True,
                   canGoPrevious=True, canSeek=True, pos=74000, length=212000, volume=60, aesyArt=cover),
            packet("systemvolume", sinkList=[{"name": "s", "description": "Phone", "volume": 60, "maxVolume": 100, "muted": False}]),
            note("n1", "Calendar", "Design review", "Today, 15:00 – 15:45", ("#3b6fe0", "roundrectangle 26,30 70,68 6,6")),
            note("n2", "Mail", "Your parcel is on its way", "It arrives tomorrow between 9 and 13.", ("#d9553f", "polygon 22,32 74,32 48,54")),
            note("n3", "Messages", "Sam", "Are you still coming at eight, or shall we save you a plate? 🍝", ("#1f9d62", "circle 48,46 48,24"), face, requestReplyId="r1"),
            transfer(3, "Patagonia trip.mp4", 100 << 20, 700 << 20, "active", True), transfer(3, "Patagonia trip.mp4", 420 << 20, 700 << 20, "active", True)]


def entry(name, size=None):
    return {"name": name, **({} if size is None else {"size": size, "modified": 1798640400000})}


TREE = {
    (): [entry("DCIM"), entry("Documentos"), entry("Muchas"), entry("Vacía")],
    ("DCIM",): [entry("Camera"), entry("Screenshots")],
    ("DCIM", "Camera"): [entry("Bariloche"), entry("VID_20261230_201455.mp4", 734003200), entry("IMG_20261230_201402.jpg", 4123456),
                         entry("Un nombre larguísimo de esos que pone la gente cuando no quiere perder nada, versión final 2 (corregida).pdf", 918273), entry("nota.txt", 0)],
    ("Muchas",): [entry(f"foto {n:04}.jpg", 1000 * n) for n in range(1000)],
    ("Vacía",): [],
}


def look(asked):
    """Lo que contestaría el teléfono al pedirle una carpeta."""
    body = asked.get("packet", {}).get("body", {})
    path = body.get("list")
    if path is None or asked["packet"]["type"] != "aesy.folder.request":
        return []
    found = {"entries": TREE[tuple(path)], "cut": len(TREE[tuple(path)]) == 1000} if tuple(path) in TREE else {"why": "gone"}
    return [{"event": "packet", "id": PHONE["id"], "packet": {"type": "aesy.folder", "body": {"path": path, **found}}}]


SCENES = {
    "carpetas": [devices({**PHONE, "folders": True}, LAPTOP), FOLDER, BATTERY, {"event": "shares", "shares": [
        {"name": "Fotos", "path": "/home/ana/Fotos", "ok": True}, {"name": "ana", "path": "/home/ana", "ok": False}]}],
    "nadie": [devices()],
    "equipo": [devices(PHONE, LAPTOP, NEAR), HOSTS, FOLDER, TAILNET, BATTERY, *NOTICES, *MEDIA],
    "avisos": [devices(PHONE), BATTERY, *MANY],
    "responder": [devices(PHONE), BATTERY, *MANY, {"event": "reply", "id": PHONE["id"], "notice": "Mensajes5"}],
    "enviando": [devices(PHONE, LAPTOP), BATTERY, transfer(2, "fotos/IMG_2041.jpg", 0, 9000000, "failed", why="integrity"),
                 transfer(1, "contrato firmado.pdf", 482113, 482113, "done", True, path="/tmp/contrato firmado.pdf"),
                 transfer(3, "Viaje a Bariloche 4K.mp4", 100 << 20, 700 << 20, "active"), transfer(3, "Viaje a Bariloche 4K.mp4", 260 << 20, 700 << 20, "active")],
    "bajando": [devices({**PHONE, "folders": True}, LAPTOP), BATTERY, *[transfer(n, f"foto {n:04}.jpg", 4 << 20, 4 << 20, "done", True, path=f"/tmp/foto {n:04}.jpg") for n in range(30)],
                transfer(31, "foto 0031.jpg", 1 << 20, 4 << 20, "active", True)],
    "codigo": [devices(LAPTOP, {**NEAR, "asking": {"code": "7F3A91C2", "theirs": True, "confirmed": False, "left": 24}})],
    "pedido": [devices(LAPTOP, {**NEAR, "asking": {"code": "7F3A91C2", "theirs": False, "confirmed": False, "left": 24}})],
    "sinred": [devices({**PHONE, "online": False}, LAPTOP)],
    "nuevo": [devices(NEAR)],
    "cargando": [devices(PHONE), packet("battery", currentCharge=36, isCharging=True, thresholdEvent=0), *NOTICES],
    "baja": [devices(PHONE), packet("battery", currentCharge=9, isCharging=False, thresholdEvent=1), *NOTICES],
    "sonando": [devices(PHONE), BATTERY, {"event": "packet", "id": PHONE["id"], "packet": {"type": "aesy.ringing", "body": {"on": True}}}],
    "copiado": [devices(PHONE), BATTERY, *NOTICES, *MEDIA, {"event": "clips", "clips": [
        {"no": 9, "text": "https://github.com/Alejopek/Aesy"}, {"no": 8, "text": "Nos vemos a las 8 en lo de siempre 👍🏽", "from": PHONE["name"]},
        {"no": 7, "text": "blood build desktop -o build/aesy-ventana && systemctl --user restart aesyd.service, y después abrir la ventana de nuevo para ver los cambios"},
        *({"no": n, "text": f"Renglón {n}"} for n in range(6, 0, -1))]}],
    "impostor": [devices({**PHONE, "online": False, "impostor": True})],
}


def main():
    path, scene = sys.argv[1], sys.argv[2]
    if scene in ("imagenes", "muestra"):
        SCENES[scene] = with_pictures() if scene == "imagenes" else showcase()
    log = open(sys.argv[3], "a") if len(sys.argv) > 3 else None
    server = socket.socket(socket.AF_UNIX)
    server.bind(path)
    server.listen(4)
    while True:
        client, _ = server.accept()
        for line in client.makefile("r"):
            if log:
                print(line.strip(), file=log, flush=True)
            out = [{"ok": True}]
            asked = json.loads(line)
            if asked["do"] == "watch":
                out += SCENES[scene]
            if asked["do"] == "mcp_end":
                out = [{"ok": False, "why": "bad"}]
            if asked["do"] == "picture":
                out.append(PICTURES[asked["key"]])
            if asked["do"] == "send":
                out += look(asked)
            client.sendall("".join(json.dumps(o, ensure_ascii=False) + "\n" for o in out).encode())


if __name__ == "__main__":
    main()
