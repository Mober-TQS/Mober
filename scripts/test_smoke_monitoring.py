import json
import os
import runpy
import unittest
from pathlib import Path
from unittest.mock import patch


with patch.dict(os.environ, MOBER_PROMETHEUS_PORT="9090", MOBER_GRAFANA_PORT="3000",
                GRAFANA_USER="test", GRAFANA_PASSWORD="test"):
    smoke = runpy.run_path(str(Path(__file__).with_name("smoke-monitoring.py")))


class MonitoringTest(unittest.TestCase):
    def setUp(self):
        self.dashboard = json.loads(smoke["DASHBOARD"].read_text(encoding="utf-8"))
        self.source = dict(type="prometheus", uid="local", isDefault=True,
                           url="http://prometheus:9090")
        self.rules = [dict(name=name, type="alerting", health="ok", state="inactive")
                      for name in smoke["ALERTS"]]

    def test_valid_configuration(self):
        uid = smoke["check_datasource"](self.source)
        smoke["check_dashboard"](self.dashboard, uid)
        smoke["check_rules"]([{"rules": self.rules}])

    def test_wrong_datasource(self):
        for change in (dict(url="http://other:9090"), dict(isDefault=False),
                       dict(type="other"), dict(uid="")):
            with self.subTest(change=change), self.assertRaises(RuntimeError):
                smoke["check_datasource"]({**self.source, **change})

    def test_empty_panels(self):
        with self.assertRaises(RuntimeError):
            smoke["check_dashboard"]({"panels": [{}] * 4}, "local")

    def test_altered_or_hidden_query(self):
        target = self.dashboard["panels"][0]["targets"][0]
        for change in (dict(hide=True), dict(expr="vector(1)"), dict(datasource={"uid": "other"})):
            with self.subTest(change=change), patch.dict(target, change), self.assertRaises(RuntimeError):
                smoke["check_dashboard"](self.dashboard, "local")

    def test_missing_or_unhealthy_alert(self):
        with self.assertRaises(RuntimeError):
            smoke["check_rules"]([{"rules": self.rules[1:]}])
        self.rules[0]["health"] = "err"
        with self.assertRaises(RuntimeError):
            smoke["check_rules"]([{"rules": self.rules}])

    def test_prometheus_unavailable(self):
        with patch.dict(smoke["check"].__globals__, get=unittest.mock.Mock(
                side_effect=[b"jvm_memory_used_bytes", RuntimeError("Prometheus offline")])):
            with self.assertRaisesRegex(RuntimeError, "Prometheus offline"):
                smoke["check"]()

    def test_failed_scrape(self):
        target = {"labels": {"job": "mober-backend"}, "health": "down"}
        responses = [b"jvm_memory_used_bytes", b"ready", {"data": {"activeTargets": [target]}}]
        with patch.dict(smoke["check"].__globals__, get=unittest.mock.Mock(side_effect=responses)):
            with self.assertRaisesRegex(RuntimeError, "scrape"):
                smoke["check"]()
