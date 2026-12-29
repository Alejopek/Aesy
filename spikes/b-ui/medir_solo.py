"""Mide una sola ventana de la prueba B: cuadros perdidos en cada fase y cuadros cuando Hyprland la
tapa al mandarla a otro espacio de trabajo. Tarda unos 14 s. Mueve solo la ventana que abre."""
import json, os, re, subprocess, sys, threading, time

here = os.path.dirname(os.path.abspath(__file__))
hz = 60


def move():
    clients = json.loads(subprocess.run(["hyprctl", "clients", "-j"], capture_output=True, text=True).stdout)
    address = next(c["address"] for c in clients if c["pid"] == proc.pid)
    call = f'hl.dsp.window.move({{ window = "address:{address}", workspace = "special:aesy-prueba", follow = false }})'
    print("mover:", subprocess.run(["hyprctl", "dispatch", call], capture_output=True, text=True).stdout.strip())
    clients = json.loads(subprocess.run(["hyprctl", "clients", "-j"], capture_output=True, text=True).stdout)
    print("espacio:", next(c["workspace"]["name"] for c in clients if c["pid"] == proc.pid))
    moved.set()


env = {**os.environ, "AESY_SCRIPT": "1", "AESY_SOLO": "1", "WAYLAND_DEBUG": "client"}
proc = subprocess.Popen([os.path.join(here, "build/aesy-ui")], env=env, stderr=subprocess.PIPE, text=True, errors="replace")
moved, name, frames, spans = threading.Event(), None, {}, {}
for line in proc.stderr:
    now = time.monotonic()
    if line.startswith("FASE "):
        name = line.split()[1]
        if name == "transferencia":
            threading.Timer(3, move).start()
        if name == "corte":
            hidden_for = now - since
            break
    elif name == "transferencia" and moved.is_set():
        name, since = "tapada", now
    spans.setdefault(name, [now, now])[1] = now
    m = re.search(r"\[(\d+):(\d+):([\d.]+)\].*-> wl_surface[#@]\d+\.attach\(wl_buffer", line)
    if m and "discarded" not in line:
        frames.setdefault(name, []).append((int(m[1]) * 3600 + int(m[2]) * 60 + float(m[3])) * 1000)
proc.kill()
if not frames.get("transferencia"):
    sys.exit("la traza no tiene cuadros: el resultado no vale")
for phase, (start, end) in spans.items():
    at = frames.get(phase, [])
    gaps = [b - a for a, b in zip(at, at[1:])]
    if phase == "tapada":
        # La transferencia sigue pidiendo animar. Los primeros cuadros son la animación de salida de Hyprland.
        last = (at[-1] - at[0]) / 1000 if at else 0
        print(f"tapada         {len(at)} cuadros, todos en los primeros {last:.2f} s. Después, {hidden_for - last:.1f} s sin cuadros")
    elif phase and gaps:
        lost = sum(round(g * hz / 1000) - 1 for g in gaps if g > 1500 / hz)
        print(f"{phase:14} {len(at):4} cuadros en {end - start:.1f} s  p50 {sorted(gaps)[len(gaps) // 2]:.1f} ms  max {max(gaps):.1f} ms  huecos de mas de 25 ms: {sum(g > 25 for g in gaps)}  vsync sin cuadro: {lost}")
