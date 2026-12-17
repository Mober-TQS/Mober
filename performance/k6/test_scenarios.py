"""Regressões de falsos positivos em k6, sem acesso a serviços externos."""
import json
import subprocess
import threading
import unittest
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path


class Stub(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def reply(self, status, body):
        self.send_response(status)
        self.send_header("Content-Type", "application/json")
        self.end_headers()
        self.wfile.write(json.dumps(body).encode())

    def do_GET(self):
        if self.path.startswith("/api/hubs/availability"):
            bikes = [{"fleetId": "test", "battery": 80}]
            hub = dict(identifier="H", name="Hub", latitude=40, longitude=-8, distanceKm=1,
                       availableCount=1, bikes=bikes, freeSlots=1)
            self.reply(200, [] if self.server.mode == "empty" else [hub])
        elif self.path == "/api/bicycles/test":
            self.reply(200, {"fleetId": "test", "status": "RESERVADA", "batteryPercent": 80})
        else:
            self.reply(404, {})

    def do_POST(self):
        self.rfile.read(int(self.headers["Content-Length"]))
        if self.path == "/api/auth/register":
            self.reply(201, {})
        elif self.path == "/api/auth/login":
            self.reply(200, {} if self.server.mode == "token" else {"token": "test"})
        elif self.path == "/api/reservations":
            self.reply(409, {"code": "BICYCLE_NOT_ELIGIBLE"})
        else:
            self.reply(404, {})


class ScenarioTests(unittest.TestCase):
    def rejected(self, mode, reason, script="slo-ride.js"):
        with ThreadingHTTPServer(("127.0.0.1", 0), Stub) as server:
            server.mode = mode
            thread = threading.Thread(target=server.serve_forever, daemon=True)
            thread.start()
            try:
                result = subprocess.run(
                    ["k6", "run", "--quiet", "--no-usage-report", "--include-system-env-vars=false",
                     "-e", f"BASE_URL=http://127.0.0.1:{server.server_port}",
                     "-e", "TEST_BIKE=test", "-e", "FULL_HUB=H2",
                     "-e", "ADMIN_EMAIL=test@example.test", "-e", "ADMIN_PASSWORD=test", script],
                    cwd=Path(__file__).parent, capture_output=True, timeout=10, text=True)
            finally:
                server.shutdown()
                thread.join()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn(reason, result.stdout + result.stderr)

    def test_environment_guards(self):
        staging = "http://deti-tqs-16.ua.pt:8081"
        for script, url, reason in [
            ("slo-load.js", "http://deti-tqs-16.ua.pt:8080", "Destino fora"),
            ("slo-load.js", staging, "exige modo local"),
            ("slo-spike-stress.js", staging, "pico está limitado"),
            ("slo-ride.js", staging, "stack local"),
            ("slo-progressive.js", staging, "stress progressivo local"),
            ("slo-telemetry.js", staging, "telemetry.py"),
        ]:
            with self.subTest(script=script, url=url):
                result = subprocess.run(
                    ["k6", "inspect", "-e", f"BASE_URL={url}", "-e", "STEP_VUS=25",
                     "-e", f"TEST_RESERVATIONS={str(script == 'slo-load.js').lower()}",
                     "-e", "TEST_BIKE=test", "-e", "FULL_HUB=test", script],
                    cwd=Path(__file__).parent, capture_output=True, timeout=10, text=True)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn(reason, result.stderr)

    def test_empty_map(self):
        self.rejected("empty", "dedicated bike available")

    def test_all_conflicts(self):
        self.rejected("conflicts", "exactly one reservation created")

    def test_missing_token(self):
        self.rejected("token", "login 200 + JWT")

    def test_unavailable_fleet(self):
        self.rejected("unavailable", "dedicated available bike", "slo-spike-stress.js")


if __name__ == "__main__":
    unittest.main()
