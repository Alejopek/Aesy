"""Uso: python3 -I servidor.py 192.168.1.56 prueba.csv"""

import argparse
import csv
import math
import select
import socket
import time
from datetime import datetime, timezone
from ipaddress import IPv4Address

PERIOD = 5
MAX_SAMPLES = 4096


def utc():
    return datetime.now(timezone.utc).isoformat(timespec="milliseconds")


def percentiles(samples):
    if not samples:
        return "", "", ""
    ordered = sorted(samples)
    return tuple(ordered[math.ceil(len(ordered) * p / 100) - 1] for p in (50, 95, 100))


# Sin TLS solo para este experimento. P y H son bytes fijos sin datos reales.
def run(server, stream):
    rows = csv.writer(stream)
    rows.writerow(("utc", "evento", "reconexiones", "hueco_ms", "max_ms",
                   "p_utc", "demora_ms", "p50_ms", "p95_ms", "max_demora_ms"))
    stream.flush()
    sessions = 0
    last = None
    maximum = 0
    samples = []

    def record(event, ping="", delay="", summary=("", "", "")):
        nonlocal last, maximum
        now = time.monotonic_ns()
        gap = (now - last) // 1_000_000 if last is not None else 0
        maximum = max(maximum, gap)
        if event == "latido":
            last = now
        rows.writerow((utc(), event, max(0, sessions - 1), gap, maximum, ping, delay, *summary))
        stream.flush()

    try:
        while len(samples) < MAX_SAMPLES:
            conn, _ = server.accept()
            with conn:
                previous = None
                ping = ""
                try:
                    while len(samples) < MAX_SAMPLES:
                        # Una sola P pendiente. Su envío y su respuesta comparten el plazo.
                        conn.settimeout(PERIOD)
                        ping = utc()
                        start = time.monotonic_ns()
                        conn.sendall(b"P")
                        remaining = PERIOD - (time.monotonic_ns() - start) / 1e9
                        if remaining <= 0:
                            raise TimeoutError
                        conn.settimeout(remaining)
                        data = conn.recv(2)
                        now = time.monotonic_ns()
                        if not data:
                            break
                        if now - start >= PERIOD * 1_000_000_000:
                            raise TimeoutError
                        if data != b"H" or (previous is not None and now - previous < 500_000_000):
                            record("inválido", ping)
                            break
                        if previous is None:
                            sessions += 1
                            record("conexión" if sessions == 1 else "reconexión")
                        previous = now
                        samples.append(round((now - start) / 1e6, 3))
                        record("latido", ping, samples[-1])
                        ping = ""
                        # Un segundo byte antes de la próxima P no corresponde a ningún pedido.
                        wait = max(0, PERIOD - (time.monotonic_ns() - start) / 1e9)
                        if select.select([conn], [], [], wait)[0]:
                            if conn.recv(1):
                                record("inválido")
                            break
                except TimeoutError:
                    record("silencio", ping)
                except OSError:
                    record("error TCP", ping)
                if previous is not None:
                    record("desconexión")
            time.sleep(0.5)
    except KeyboardInterrupt:
        pass
    summary = percentiles(samples)
    record("fin", summary=summary)
    print(f"Reconexiones {max(0, sessions - 1)} | Hueco máximo {maximum} ms")
    if samples:
        print(f"{len(samples)} respuestas | p50 {summary[0]} ms | p95 {summary[1]} ms | máximo {summary[2]} ms")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description="Latidos de Aesy C en TCP 41716")
    parser.add_argument("ip", type=IPv4Address)
    parser.add_argument("csv")
    args = parser.parse_args()
    with socket.create_server((str(args.ip), 41716), backlog=1) as listener:
        with open(args.csv, "x", newline="", encoding="utf-8") as output:
            print(f"Escuchando en {args.ip}:41716", flush=True)
            run(listener, output)
