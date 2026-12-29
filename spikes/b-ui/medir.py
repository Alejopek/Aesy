"""Mide la prueba B. Corre el guion dos veces: con la traza de Wayland para contar cuadros, y sin ella
para medir CPU. Guarda capturas de las superficies propias, nunca de la pantalla entera."""
import json, os, re, shutil, subprocess, sys, threading, time

here = os.path.dirname(os.path.abspath(__file__))
out = os.path.join(here, "build")
scheme = os.path.join(out, "scheme.json")
tick = os.sysconf("SC_CLK_TCK")
shots = {"reposo": 2.5, "transferencia": 3, "corte": 1, "vuelta": 1.5}


def geometry():
    pid = proc.pid
    clients = json.loads(subprocess.run(["hyprctl", "clients", "-j"], capture_output=True, text=True).stdout)
    boxes = {}
    for c in clients:
        if c["pid"] == pid:
            boxes["ventana"] = (*c["at"], *c["size"])
    layers = json.loads(subprocess.run(["hyprctl", "layers", "-j"], capture_output=True, text=True).stdout)
    for monitor in layers.values():
        for level in monitor["levels"].values():
            for l in level:
                if l.get("pid") == pid:
                    boxes["panel"] = (l["x"], l["y"], l["w"], l["h"])
    return boxes


def shoot(phase):
    for name, (x, y, w, h) in geometry().items():
        subprocess.run(["grim", "-g", f"{x},{y} {w}x{h}", os.path.join(out, f"{phase}-{name}.png")])


def cpu():
    with open(f"/proc/{proc.pid}/stat") as f:
        fields = f.read().rsplit(")", 1)[1].split()
    return (int(fields[11]) + int(fields[12])) / tick


def rss():
    with open(f"/proc/{proc.pid}/status") as f:
        return int(re.search(r"VmRSS:\s+(\d+)", f.read()).group(1)) / 1024


def run(trace):
    global proc
    shutil.copy(os.path.expanduser("~/.local/state/caelestia/scheme.json"), scheme)
    env = {**os.environ, "AESY_SCRIPT": "1", "AESY_SCHEME": scheme}
    if trace:
        env["WAYLAND_DEBUG"] = "client"
    proc = subprocess.Popen([os.path.join(out, "aesy-ui")], env=env, stderr=subprocess.PIPE, text=True, errors="replace")
    phases, name, timers = {}, None, []
    for line in proc.stderr:
        now = time.monotonic()
        if line.startswith("FASE "):
            if name:
                phases[name].update(end=now, cpu1=cpu(), rss=rss())
            name = line.split()[1]
            phases[name] = {"start": now, "cpu0": cpu(), "commits": {}, "times": {}}
            if trace and name in shots:
                timers.append(threading.Timer(shots[name], shoot, [name]))
                timers[-1].start()
            if trace and name == "vuelta":
                data = json.load(open(scheme))
                data["colours"].update(surface="fff8f7", surfaceContainerHigh="f7e4e1", onSurface="271816",
                                       onSurfaceVariant="5d3f3b", primary="b3261e", onPrimary="ffffff")
                json.dump(data, open(scheme + ".tmp", "w"))
                os.replace(scheme + ".tmp", scheme)
            continue
        if name and "discarded" not in line:
            m = re.search(r"\[(\d+):(\d+):([\d.]+)\].*-> (wl_surface[#@]\d+)\.commit", line)
            if m:
                at = (int(m[1]) * 3600 + int(m[2]) * 60 + float(m[3])) * 1000
                phases[name]["commits"][m[4]] = phases[name]["commits"].get(m[4], 0) + 1
                phases[name]["times"].setdefault(m[4], []).append(at)
        elif not trace:
            print("stderr:", line.rstrip()[:300])
    proc.wait()
    phases.pop(name, None) if "end" not in phases.get(name, {}) else None
    return phases


print("== cuadros por segundo, segun los commits que recibe Hyprland")
traced = run(True)
if not any(p["commits"] for p in traced.values()):
    sys.exit("la traza no tiene commits: el medidor no entiende el formato, el resultado no vale")
for name, p in traced.items():
    secs = p["end"] - p["start"]
    for surface, n in sorted(p["commits"].items()):
        gaps = sorted(b - a for a, b in zip(p["times"][surface], p["times"][surface][1:]))
        worst = f"  p50 {gaps[len(gaps) // 2]:.1f} ms  p99 {gaps[int(len(gaps) * .99)]:.1f} ms  max {gaps[-1]:.1f} ms" if gaps else ""
        print(f"{name:14} {surface:16} {n:4} commits en {secs:.1f} s = {n / secs:5.1f}/s{worst}")
    if not p["commits"]:
        print(f"{name:14} ninguna superficie: 0 commits en {secs:.1f} s")
print("== CPU de un nucleo, sin traza")
for name, p in run(False).items():
    secs = p["end"] - p["start"]
    print(f"{name:14} {(p['cpu1'] - p['cpu0']) / secs * 100:5.1f} %   RSS {p['rss']:.0f} MB")
