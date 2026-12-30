#!/usr/bin/env python3
"""Cuadros y CPU de la ventana real. Necesita un Hyprland en marcha. Uso: medir.py [SEGUNDOS]
Los cuadros salen de los commits que recibe el compositor. La CPU se mide aparte, sin traza."""
import json, os, re, signal, subprocess, sys, tempfile, time

SECS = float(sys.argv[1]) if len(sys.argv) > 1 else 6
HERE = os.path.dirname(os.path.abspath(__file__))
WINDOW = os.path.join(HERE, "../../build/aesy-ventana")
TICK = os.sysconf("SC_CLK_TCK")


def hypr(*args):
    return subprocess.run(["hyprctl", *args], capture_output=True, text=True).stdout


def cpu(pid):
    f = open(f"/proc/{pid}/stat").read().rsplit(")", 1)[1].split()
    return (int(f[11]) + int(f[12])) / TICK


def memory(pid):
    return int(re.search(r"Pss:\s+(\d+)", open(f"/proc/{pid}/smaps_rollup").read())[1]) / 1024


def run(scene, hidden, trace, motion):
    d = tempfile.mkdtemp(prefix="aesy-medir-")
    os.mkdir(d + "/config")
    json.dump({"motion": motion, "language": "es"}, open(d + "/config/ventana.json", "w"))
    fake = subprocess.Popen([sys.executable, "-I", HERE + "/daemon.py", d + "/s", scene])
    while not os.path.exists(d + "/s"):
        time.sleep(0.02)
    env = {**os.environ, "AESY_SOCKET": d + "/s", "AESY_CONFIG": d + "/config", "DBUS_SESSION_BUS_ADDRESS": ""}
    if trace:
        env["WAYLAND_DEBUG"] = "1"
    log = open(d + "/traza", "w+")
    win = subprocess.Popen([WINDOW], env=env, stderr=log, stdout=subprocess.DEVNULL)
    try:
        time.sleep(2.5)
        if hidden:
            at = next(c["address"] for c in json.loads(hypr("clients", "-j")) if c["title"] == "Aesy")
            hypr("dispatch", f'hl.dsp.window.move({{ window = "address:{at}", workspace = "special:aesy-medir", follow = false }})')
            time.sleep(1.5)
        start, used = os.path.getsize(d + "/traza"), cpu(win.pid)
        time.sleep(SECS)
        used, mem = cpu(win.pid) - used, memory(win.pid)
        log.seek(start)
        times = []
        for line in log.read().splitlines():
            m = re.search(r"\[\s*(?:(\d+):(\d+):)?([\d.]+)\].*-> wl_surface[#@]\d+\.commit", line)
            if m:
                times.append(((int(m[1]) * 3600 + int(m[2]) * 60 + float(m[3])) if m[1] else float(m[3]) / 1000) * 1000)
        return used / SECS * 100, mem, times
    finally:
        for p in (win, fake):
            p.send_signal(signal.SIGTERM)
            p.wait()


SCENES = os.environ.get("ESCENAS", "").split(",")
for title, scene, hidden, motion in [("reposo, con latido", "equipo", False, "full"), ("reposo, ahorro", "sinred", False, "saver"),
                                     ("oculta", "equipo", True, "full"), ("oculta, enviando", "enviando", True, "full"), ("enviando", "enviando", False, "full")]:
    if SCENES != [""] and title not in SCENES:
        continue
    _, _, times = run(scene, hidden, True, motion)
    used, mem, _ = run(scene, hidden, False, motion)
    gaps = sorted(b - a for a, b in zip(times, times[1:]))
    detail = f"  entre cuadros: p50 {gaps[len(gaps) // 2]:.1f} ms, p99 {gaps[int(len(gaps) * .99)]:.1f} ms, peor {gaps[-1]:.1f} ms" if gaps else ""
    print(f"{title:20} {len(times) / SECS:5.1f} cuadros/s  CPU {used:5.1f} %  memoria {mem:.0f} MB{detail}", flush=True)
