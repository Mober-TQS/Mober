"""Testes locais do deploy. Não precisam de secrets nem de acesso à VM."""
import json
import os
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DASHBOARD = "observability/grafana/dashboards/mober-slo-dashboard.json"


def compose(**ports):
    env = {k: v for k, v in os.environ.items() if not k.startswith(("MOBER_", "COMPOSE_"))}
    output = subprocess.check_output(
        ["docker", "compose", "--env-file", "/dev/null", "config", "--format", "json"],
        cwd=ROOT, env={**env, **ports})
    return json.loads(output)["services"]


class DeploymentTest(unittest.TestCase):
    def setUp(self):
        work = tempfile.TemporaryDirectory()
        self.addCleanup(work.cleanup)
        self.home = Path(work.name)
        self.dest = self.home / "mober-staging"
        self.dest.mkdir()
        # Nunca executar um deploy real, mesmo se a validação regredir.
        fake = self.home / "docker"
        fake.write_text("#!/bin/sh\ntouch \"$HOME/docker-called\"\nexit 1\n")
        fake.chmod(0o700)

    def script(self, name, *args, **env):
        return subprocess.run(
            ["bash", ROOT / "scripts" / name, *args], cwd=self.home, capture_output=True,
            env={"HOME": str(self.home), "PATH": f"{self.home}:{os.environ['PATH']}", **env})

    def test_invalid_credentials_stop_before_docker(self):
        for project in ("mober", "mober-staging"):
            for user, password in (("", "test"), ("test", ""), ("test", "admin")):
                with self.subTest(project=project, user=user, password=password):
                    result = self.script("deploy-stack.sh", project, GRAFANA_USER=user,
                                         GRAFANA_PASSWORD=password)
                    self.assertNotEqual(result.returncode, 0)
                    self.assertIn(b"GRAFANA_", result.stderr)
                    self.assertFalse((self.home / "docker-called").exists())

    def test_staging_sync(self):
        (self.home / "staging").symlink_to(ROOT)
        sentinel = self.dest / ".env"
        sentinel.write_text("untouched")
        for _ in range(2):
            result = self.script("prepare-staging.sh")
            self.assertEqual(result.returncode, 0, result.stderr)
            stale = (self.dest / DASHBOARD).with_name("old.json")
            self.assertFalse(stale.exists())
            self.assertEqual((self.dest / DASHBOARD).read_bytes(), (ROOT / DASHBOARD).read_bytes())
            self.assertEqual(sentinel.read_text(), "untouched")
            stale.write_text("{}")

    def test_independent_monitoring_config_hashes(self):
        shutil.copytree(ROOT / "observability", self.home / "observability")
        (self.home / "docker").write_text(
            '#!/bin/sh\necho "$MOBER_PROMETHEUS_CONFIG_HASH $MOBER_GRAFANA_CONFIG_HASH $@"\n'
        )

        def hashes():
            result = self.script("deploy-stack.sh", "mober", GRAFANA_USER="test",
                                 GRAFANA_PASSWORD="test")
            self.assertEqual(result.returncode, 0, result.stderr)
            self.assertNotIn(b"--force-recreate", result.stdout)
            return result.stdout.splitlines()[-1].split()[:2]

        initial = hashes()
        self.assertEqual(hashes(), initial)
        with (self.home / "observability/prometheus/alerts.yml").open("a") as alerts:
            alerts.write("# updated rules\n")
        prometheus, grafana = hashes()
        self.assertNotEqual(prometheus, initial[0])
        self.assertEqual(grafana, initial[1])
        with (self.home / DASHBOARD).open("a") as dashboard:
            dashboard.write("\n")
        after = hashes()
        self.assertEqual(after[0], prometheus)
        self.assertNotEqual(after[1], grafana)

    def test_monitoring_ports(self):
        staging = compose(MOBER_GRAFANA_PORT="3001", MOBER_PROMETHEUS_PORT="9091")
        for offset, services in enumerate((compose(), staging)):
            for name, internal in (("grafana", 3000), ("prometheus", 9090)):
                port, = services[name]["ports"]
                self.assertEqual(port["host_ip"], "127.0.0.1")
                self.assertEqual(int(port["published"]), internal + offset)
                self.assertEqual(port["target"], internal)


class PrometheusTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.image = compose()["prometheus"]["image"]

    def promtool(self, *args, data=b""):
        subprocess.run(["docker", "run", "--rm", "-i", "--network", "none", "--read-only",
                        "--tmpfs", "/tmp:rw,size=128m", "-v",
                        f"{ROOT}/observability/prometheus:/etc/prometheus:ro",
                        "--entrypoint", "/bin/promtool", self.image, *args],
                       input=data, check=True)

    def test_config_and_rules(self):
        self.promtool("check", "config", "/etc/prometheus/prometheus.yml")

    def test_error_rate_panel(self):
        panels = json.loads((ROOT / DASHBOARD).read_text(encoding="utf-8"))["panels"]
        expr = next(p for p in panels if p["id"] == 3)["targets"][0]["expr"]
        tests = []
        # Incrementos por intervalo de 10 s. None representa uma série ausente.
        for name, ok, errors, expected in [
            ("success", 10, None, 0), ("mixed", 8, 2, 20), ("errors", None, 10, 100),
            ("idle", 0, 0, None), ("missing", None, None, None),
        ]:
            series = [
                {"series": 'http_server_requests_seconds_count{application="Mober Backend",'
                           f'status="{code}"}}', "values": f"0+{count}x6"}
                for code, count in [(200, ok), (503, errors)] if count is not None
            ]
            samples = [] if expected is None else [{"labels": "{}", "value": expected}]
            tests.append({"name": name, "interval": "10s", "input_series": series,
                          "promql_expr_test": [{"expr": expr, "eval_time": "1m",
                                               "exp_samples": samples}]})
        self.promtool("test", "rules", "/dev/stdin", data=json.dumps({"tests": tests}).encode())
