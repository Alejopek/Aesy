#!/usr/bin/env python3
"""Daemon de mentira para dibujar cada pantalla de la ventana. Uso: daemon.py SOCKET ESCENA [DESTINO]
Anota en DESTINO lo que la ventana le pide."""
import json, socket, sys

ALL = ["battery", "ping", "find", "text", "files", "clipboard", "notifications", "input", "media", "volume", "theme"]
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
SCENES = {
    "nadie": [devices()],
    "equipo": [devices(PHONE, LAPTOP, NEAR), HOSTS, BATTERY, *NOTICES, *MEDIA],
    "avisos": [devices(PHONE), BATTERY, *MANY],
    "responder": [devices(PHONE), BATTERY, *MANY, {"event": "reply", "id": PHONE["id"], "notice": "Mensajes5"}],
    "enviando": [devices(PHONE, LAPTOP), BATTERY, transfer(2, "fotos/IMG_2041.jpg", 0, 9000000, "failed", why="integrity"),
                 transfer(1, "contrato firmado.pdf", 482113, 482113, "done", True, path="/tmp/contrato firmado.pdf"),
                 transfer(3, "Viaje a Bariloche 4K.mp4", 100 << 20, 700 << 20, "active"), transfer(3, "Viaje a Bariloche 4K.mp4", 260 << 20, 700 << 20, "active")],
    "codigo": [devices(LAPTOP, {**NEAR, "asking": {"code": "7F3A91C2", "theirs": True, "confirmed": False, "left": 24}})],
    "pedido": [devices(LAPTOP, {**NEAR, "asking": {"code": "7F3A91C2", "theirs": False, "confirmed": False, "left": 24}})],
    "sinred": [devices({**PHONE, "online": False}, LAPTOP)],
    "nuevo": [devices(NEAR)],
    "impostor": [devices({**PHONE, "online": False, "impostor": True})],
}


def main():
    path, scene = sys.argv[1], sys.argv[2]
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
            if json.loads(line)["do"] == "watch":
                out += SCENES[scene]
            client.sendall("".join(json.dumps(o, ensure_ascii=False) + "\n" for o in out).encode())


if __name__ == "__main__":
    main()
