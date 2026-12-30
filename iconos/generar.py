#!/usr/bin/env python3
"""Los íconos de Aesy, de un solo origen: los SVG, lo que lleva adentro la ventana y los recursos de Android.

    iconos/generar.py            reescribe todo. Pide fonttools y rsvg-convert.
    iconos/generar.py CARPETA    solo los SVG, para mirarlos.

Cada dibujo es una lista de planchas (dibujo, color de arriba, color de abajo, opacidad) y sale en dos estilos: de
cristal, con las planchas translúcidas, y clásico, con una tinta pareja y un corte entre plancha y plancha.
"""
import base64, os, subprocess, sys

from fontTools.pens.boundsPen import BoundsPen
from fontTools.svgLib.path import parse_path

AZUL = dict(fondo="#0b3a5c", tinta="#9adcff", luz="#6fe6ff", claro="#1fc0ff", medio="#0a8bff", hondo="#0a5be0", noche="#08399a", filo="#8fe6ff")
MENTA = dict(fondo="#0d4238", tinta="#97ecd0", luz="#8dffdc", claro="#1fe8b6", medio="#06c39a", hondo="#058a78", noche="#06594f", filo="#a5ffe6")
VIOLETA = dict(fondo="#36276b", tinta="#d2c1ff", luz="#d3bdff", claro="#a884ff", medio="#7a5cff", hondo="#5136d8", noche="#33219a", filo="#dccbff")
# Los del ícono de la 0.1.
CIELO = dict(fondo="#1c3057", tinta="#abc7ff", luz="#cfdfff", claro="#9bbcff", medio="#5a88ff", hondo="#3a5fe0", noche="#24409c", filo="#d6e3ff")


def caja(x, y, w, h, r):
    e = f"a{r:g} {r:g} 0 0 1"
    return f"M{x+r:g} {y:g}h{w-2*r:g}{e} {r:g} {r:g}v{h-2*r:g}{e} {-r:g} {r:g}h{2*r-w:g}{e} {-r:g} {-r:g}v{2*r-h:g}{e} {r:g} {-r:g}z"


PLANCHAS = {
    # El mensajero: un pájaro hecho de gotas.
    "colibri": (AZUL, [
        ("M52.5 47.5C56.5 36.5 66.5 28.2 80 26.2Q83.4 25.8 83.2 29.2C82.4 42.6 73.5 53.6 58.5 56.6C53.5 57.5 51 53 52.5 47.5z", "luz", "medio", .92),
        ("M49.6 46.4C50.4 35.8 56.4 28.2 65.8 24.2Q69 23 69.9 26.2C73 37.4 69.4 48.6 58.6 55.6C54 58.4 49.3 52.4 49.6 46.4z", "claro", "hondo", .66),
        ("M21.9 44.6L37.4 38.6C43 36.4 49 37 54 41.4C50 44.2 45 43.4 38.4 44.2L22.4 46.5A1 1 0 0 1 21.9 44.6z", "luz", "claro", .92),
        ("M36.4 43.2C34.8 37.8 38.8 33.4 43.8 33.4C49.6 33.4 52.8 37.6 54.9 42.6C58 50 62 55.2 63 64C63.9 72.4 61 79 56.6 83.2Q55.4 84.2 55.3 82.6C54.8 75 51.8 70.8 47 66C39.4 58.4 36.4 52.6 38.8 47.4C37.6 46.6 36.8 45 36.4 43.2z", "medio", "hondo", .8),
        ("M55.2 82.8C52 77 51.4 71 54.2 65C58 58 64.6 59.6 67 64.4Q67.6 65.6 67.2 66.8C64.6 73.8 61.2 79.2 56.6 83.2Q55.8 83.9 55.2 82.8z", "claro", "hondo", .6),
    ]),
    # El mismo líquido, al mismo nivel, en las dos.
    "pantallas": (VIOLETA, [
        (caja(36, 73, 30, 6.2, 3.1), "hondo", "noche", .9),
        (caja(42.5, 66.6, 17, 9.4, 3.1), "hondo", "noche", .9),
        (caja(25.5, 29, 51, 37.4, 9.5), "medio", "noche", .72),
        ("M25.5 51C33 44.6 41 44.6 50 49.6C59 54.6 67.5 54 76.5 48.6V56.9a9.5 9.5 0 0 1-9.5 9.5h-32a9.5 9.5 0 0 1-9.5-9.5z", "claro", "hondo", .86),
        (caja(60.5, 38.5, 22, 40.7, 7), "medio", "hondo", .5),
        ("M60.5 53.6C66.4 54.2 71.6 51.6 76.5 48.6C78.6 47.4 80.6 46.8 82.5 46.8V72.2a7 7 0 0 1-7 7h-8a7 7 0 0 1-7-7z", "luz", "claro", .84),
    ]),
    # Dos hojas que se cruzan arriba y una gota en el medio.
    "inicial": (MENTA, [
        ("M50.6 29.6C47.2 33.6 50.2 42 55 52L65.5 73.5C68.2 79 73.5 81 77.7 78.6C82 76.2 83 71 80.4 65.8L64.5 34.5C61.2 28 54.2 25.4 50.6 29.6z", "medio", "noche", .86),
        ("M57.4 29.6C60.8 33.6 57.8 42 53 52L42.5 73.5C39.8 79 34.5 81 30.3 78.6C26 76.2 25 71 27.6 65.8L43.5 34.5C46.8 28 53.8 25.4 57.4 29.6z", "claro", "hondo", .78),
        ("M54 49.6C58.5 56.6 63.2 61.8 63.2 68.2A9.2 9.2 0 0 1 44.8 68.2C44.8 61.8 49.5 56.6 54 49.6z", "luz", "claro", .94),
    ]),
    # Dos equipos y el hilo que los une.
    "hilo": (CIELO, [
        (caja(20, 42.5, 28, 23, 11.5), "medio", "noche", .84),
        ("M33.5 49.4C34.9 49.4 35.3 48.6 37.4 45.6C39.6 42.6 43.5 37.9 50 37.9C56.1 37.9 59.4 43.5 60.8 47.9C62.2 52.2 63.1 56.8 64.2 59.2A4.6 4.6 0 0 1 55.8 63C53.9 58.8 53.1 54 52.1 50.7C51 47.4 50.7 47.1 50 47.1C47.5 47.1 46.9 48.2 44.9 50.9C42.9 53.7 39.6 58.6 33.5 58.6A4.6 4.6 0 0 1 33.5 49.4z", "claro", "hondo", .84),
        ("M59.7 45C61.6 49.2 62.4 54 63.4 57.3C64.5 60.6 64.8 60.9 65.5 60.9C68 60.9 67.8 60.3 69.3 57.6C70.8 54.8 73.9 49.4 80 49.4A4.6 4.6 0 0 1 80 58.6C78.6 58.6 79 58.9 77.4 61.9C75.7 65 72 70.1 65.5 70.1C59.4 70.1 56.1 64.5 54.7 60.1C53.3 55.8 52.4 51.2 51.3 48.8A4.6 4.6 0 0 1 59.7 45z", "luz", "medio", .84),
        (caja(70, 35.5, 18, 37, 9), "claro", "hondo", .6),
    ]),
}
PRIMERO = "colibri"
# El clásico del hilo es el de la 0.1, tal cual.
CUERPOS = "M31 44h5a10 10 0 0 1 0 20h-5a10 10 0 0 1 0-20zM78 38a7.5 7.5 0 0 1 7.5 7.5v17a7.5 7.5 0 0 1-15 0v-17a7.5 7.5 0 0 1 7.5-7.5z"
HILO = "M44 54C49.5 54 49.5 40 54 40C58.5 40 57.5 68 62 68C66 68 65.5 54 72 54"

FONDO = "M54 15.4C66 15.4 74.5 15.4 81 19.6C84.2 21.6 86.4 23.8 88.4 27C92.6 33.5 92.6 42 92.6 54S92.6 74.5 88.4 81C86.4 84.2 84.2 86.4 81 88.4C74.5 92.6 66 92.6 54 92.6S33.5 92.6 27 88.4C23.8 86.4 21.6 84.2 19.6 81C15.4 74.5 15.4 66 15.4 54S15.4 33.5 19.6 27C21.6 23.8 23.8 21.6 27 19.6C33.5 15.4 42 15.4 54 15.4z"
NOCHE = [(0, "#1d2026", 1), (1, "#07080b", 1)]
BORDE = [(0, "#8a93a3", .8), (.18, "#5c6470", .25), (.85, "#5c6470", .12), (1, "#8a93a3", .5)]
# Lo que cada plancha del clásico le recorta a las de atrás.
CORTE = 2.2
AVISO = "Lo escribe iconos/generar.py. No lo edites a mano."


def alto(dibujo):
    pluma = BoundsPen(None)
    parse_path(dibujo, pluma)
    return round(pluma.bounds[1], 2), round(pluma.bounds[3], 2)


def filo(tinta):
    return [(0, tinta["filo"], .9), (.6, tinta["claro"], .5), (1, tinta["claro"], .8)]


def en_svg(nombre, plano):
    # La marca le dice a la ventana que el archivo es de Aesy y lo puede cambiar por otro.
    marca = '<svg xmlns="http://www.w3.org/2000/svg" viewBox="15 15 78 78">\n<!-- aesy: lo cambia la ventana. Si lo editás, borrá este renglón y no lo toca más. -->\n'
    tinta, planchas = PLANCHAS[nombre]
    if plano:
        rasgos = [f'<rect x="15" y="15" width="78" height="78" rx="22" fill="{tinta["fondo"]}"/>']
        for dibujo, relleno, trazo, ancho in planos(nombre):
            rasgos.append(f'<path fill="{relleno or "none"}"' + (f' stroke="{trazo}" stroke-width="{ancho:g}" stroke-linecap="round" stroke-linejoin="round"' if trazo else "") + f' d="{dibujo}"/>')
        return marca + "\n".join(rasgos) + "\n</svg>\n"
    colores, dibujos = [], []

    def degrade(clave, tramo, pasos):
        colores.append(f'<linearGradient id="{clave}" gradientUnits="userSpaceOnUse" x1="0" y1="{tramo[0]:g}" x2="0" y2="{tramo[1]:g}">'
                       + "".join(f'<stop offset="{o:g}" stop-color="{c}"' + (f' stop-opacity="{a:g}"' if a < 1 else "") + "/>" for o, c, a in pasos) + "</linearGradient>")
        return f"url(#{clave})"

    tramo = alto(FONDO)
    dibujos.append(f'<path d="{FONDO}" fill="{degrade("n", tramo, NOCHE)}" stroke="{degrade("b", tramo, BORDE)}" stroke-width=".45"/>')
    for i, (dibujo, arriba, abajo, opaco) in enumerate(planchas):
        tramo = alto(dibujo)
        dibujos.append(f'<path d="{dibujo}" fill="{degrade(f"p{i}", tramo, [(0, tinta[arriba], 1), (1, tinta[abajo], 1)])}" fill-opacity="{opaco:g}" '
                       f'stroke="{degrade(f"f{i}", tramo, filo(tinta))}" stroke-width=".38" stroke-linejoin="round"/>')
    return marca + "<defs>" + "".join(colores) + "</defs>\n" + "\n".join(dibujos) + "\n</svg>\n"


def planos(nombre):
    """El estilo clásico: (dibujo, relleno, trazo, ancho)."""
    tinta, planchas = PLANCHAS[nombre]
    if nombre == "hilo":
        return [(CUERPOS, tinta["tinta"], None, 0), (HILO, None, tinta["tinta"], 5.5)]
    rasgos, antes = [], None
    for dibujo, *color in planchas:
        # Dos seguidas del mismo color son una sola pieza: el pie del monitor.
        if color != antes:
            rasgos.append((dibujo, None, tinta["fondo"], 2 * CORTE))
        rasgos.append((dibujo, tinta["tinta"], None, 0))
        antes = color
    return rasgos


def vector(lado, vista, grupo, cuerpo):
    return (f'<!-- {AVISO} -->\n<vector xmlns:android="http://schemas.android.com/apk/res/android" xmlns:aapt="http://schemas.android.com/aapt" '
            f'android:width="{lado}dp" android:height="{lado}dp" android:viewportWidth="{vista}" android:viewportHeight="{vista}">\n<group {grupo}>\n{cuerpo}\n</group>\n</vector>\n')


def en_android(nombre, plano):
    """El frente del ícono. Achicado para que ninguna forma de lanzador le corte una punta."""
    grupo = 'android:pivotX="54" android:pivotY="54" android:scaleX=".82" android:scaleY=".82"'
    tinta, planchas = PLANCHAS[nombre]
    cuerpo = []
    if plano:
        for dibujo, relleno, trazo, ancho in planos(nombre):
            cuerpo.append(f'<path android:pathData="{dibujo}"' + (f' android:fillColor="{relleno}"' if relleno else "")
                          + (f' android:strokeColor="{trazo}" android:strokeWidth="{ancho:g}" android:strokeLineCap="round" android:strokeLineJoin="round"' if trazo else "") + "/>")
        return vector(108, 108, grupo, "\n".join(cuerpo))

    def degrade(atributo, tramo, pasos):
        pasos = "".join(f'<item android:offset="{o:g}" android:color="#{round(a * 255):02x}{c[1:]}"/>' for o, c, a in pasos)
        return (f'<aapt:attr name="android:{atributo}"><gradient android:type="linear" android:startX="0" android:endX="0" '
                f'android:startY="{tramo[0]:g}" android:endY="{tramo[1]:g}">{pasos}</gradient></aapt:attr>')

    for dibujo, arriba, abajo, opaco in planchas:
        tramo = alto(dibujo)
        cuerpo.append(f'<path android:pathData="{dibujo}" android:fillAlpha="{opaco:g}" android:strokeWidth=".38" android:strokeLineJoin="round">'
                      + degrade("fillColor", tramo, [(0, tinta[arriba], 1), (1, tinta[abajo], 1)]) + degrade("strokeColor", tramo, filo(tinta)) + "</path>")
    return vector(108, 108, grupo, "\n".join(cuerpo))


def main():
    iconos = [(n + "_plano" * plano, n, plano) for plano in (False, True) for n in PLANCHAS]
    if len(sys.argv) > 1:
        os.makedirs(sys.argv[1], exist_ok=True)
        for id, n, plano in iconos:
            with open(f"{sys.argv[1]}/{id}.svg", "w") as f:
                f.write(en_svg(n, plano))
        return
    os.chdir(os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))

    def escribir(ruta, texto):
        with open(ruta, "w") as f:
            f.write(texto)

    escribir("desktop/recursos/aesy.svg", en_svg(PRIMERO, False))
    filas = []
    for id, n, plano in iconos:
        chico = subprocess.run(["rsvg-convert", "-w", "144"], input=en_svg(n, plano).encode(), stdout=subprocess.PIPE, check=True).stdout
        dibujo = en_svg(n, plano).replace('"', '\\"').replace("\n", "\\n")
        filas.append(f'    AppIcon {{ id: "{id}", svg: "{dibujo}", png: "{base64.b64encode(chico).decode()}" }}')
    escribir("desktop/src/icons.blood", f"""namespace aesy.desktop

// {AVISO}

/// `svg`: lo que se instala. `png`: lo que se muestra al elegir, en base64.
struct AppIcon {{ id: str, svg: str, png: str }}

/// El que viene puesto.
const USUAL_ICON: str = "{PRIMERO}"
const APP_ICONS: [AppIcon; {len(filas)}] = [
{chr(10).join(filas)}
]
""")
    res = "mobile/modules/aesy/android/src/main/res"
    for id, n, plano in iconos:
        escribir(f"{res}/drawable/aesy_{id}.xml", en_android(n, plano))
        fondo = f"@color/aesy_{n}" if plano else "@drawable/aesy_night"
        # Con los íconos del color del tema, Android usa solo la opacidad: sirve el de cristal, donde las planchas se distinguen.
        escribir(f"{res}/drawable-anydpi-v26/aesy_launcher_{id}.xml", f"""<!-- {AVISO} -->
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="{fondo}"/>
    <foreground android:drawable="@drawable/aesy_{id}"/>
    <monochrome android:drawable="@drawable/aesy_{n}"/>
</adaptive-icon>
""")
    colores = "".join(f'    <color name="aesy_{n}">{tinta["fondo"]}</color>\n' for n, (tinta, _) in PLANCHAS.items())
    escribir(f"{res}/values/colors.xml", f"<!-- {AVISO} -->\n<resources>\n{colores}</resources>\n")
    escribir(f"{res}/drawable/aesy_night.xml", f"""<!-- {AVISO} -->
<shape xmlns:android="http://schemas.android.com/apk/res/android">
    <gradient android:angle="270" android:startColor="{NOCHE[0][1]}" android:endColor="{NOCHE[1][1]}"/>
</shape>
""")
    # El de la barra de estado: Android lo pinta de un color y solo mira la opacidad.
    marca = "\n".join(f'<path android:fillColor="#fff" android:fillAlpha="{max(o, .72):g}" android:pathData="{d}"/>' for d, _, _, o in PLANCHAS[PRIMERO][1])
    escribir(f"{res}/drawable/aesy_mark.xml", vector(24, 64, 'android:translateX="-20.6" android:translateY="-21.6"', marca))


main()
