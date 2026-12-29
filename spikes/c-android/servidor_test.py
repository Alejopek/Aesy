import csv
import runpy
import signal
import socket
import subprocess
import sys
import tempfile
import time
import unittest
from pathlib import Path

SERVER = Path(__file__).with_name("servidor.py")


class ServerTest(unittest.TestCase):
    def test_percentiles(self):
        percentiles = runpy.run_path(str(SERVER))["percentiles"]
        self.assertEqual(percentiles([]), ("", "", ""))
        self.assertEqual(percentiles([3]), (3, 3, 3))
        self.assertEqual(percentiles(list(range(100, 0, -1))), (50, 95, 100))

    def test_exchange(self):
        with tempfile.TemporaryDirectory(dir=SERVER.parent) as tmp:
            path = Path(tmp) / "test.csv"
            with subprocess.Popen([sys.executable, "-I", SERVER, "127.0.0.1", path],
                                  stdout=subprocess.PIPE, text=True) as server:
                try:
                    self.assertIn("Escuchando", server.stdout.readline())
                    with self.subTest("LI-2 silencio"), self.connect() as client:
                        start = time.monotonic()
                        self.assertEqual(client.recv(1), b"")
                        self.assertAlmostEqual(time.monotonic() - start, 5, delta=0.5)
                    with self.subTest("LI-5 byte inválido"), self.connect() as client:
                        client.sendall(b"?")
                        self.assertEqual(client.recv(1), b"")
                    with self.subTest("LI-3 y LI-5 respuesta duplicada"), self.connect() as client:
                        client.sendall(b"H")
                        time.sleep(0.1)
                        client.sendall(b"H")
                        self.assertEqual(client.recv(1), b"")
                    with self.subTest("reconexión y período"), self.connect() as client:
                        start = time.monotonic()
                        client.sendall(b"H")
                        self.assertEqual(client.recv(1), b"P")
                        self.assertAlmostEqual(time.monotonic() - start, 5, delta=0.5)
                        client.sendall(b"H")
                        time.sleep(0.2)
                finally:
                    server.send_signal(signal.SIGINT)
                    server.wait(timeout=3)
            with path.open() as stream:
                rows = list(csv.DictReader(stream))
            events = [r["evento"] for r in rows]
            self.assertEqual(events.count("silencio"), 1)
            self.assertEqual(events.count("inválido"), 2)
            self.assertEqual(events.count("reconexión"), 1)
            self.assertEqual(events[-1], "fin")
            delays = sorted(float(r["demora_ms"]) for r in rows if r["evento"] == "latido")
            self.assertEqual(len(delays), 3)
            self.assertEqual(float(rows[-1]["p50_ms"]), delays[1])
            self.assertEqual(float(rows[-1]["p95_ms"]), delays[2])
            self.assertEqual(float(rows[-1]["max_demora_ms"]), delays[2])

    def connect(self):
        client = socket.create_connection(("127.0.0.1", 41716), timeout=7)
        self.assertEqual(client.recv(1), b"P")
        return client


if __name__ == "__main__":
    unittest.main()
