"""Verifica a monitorização local no runner após o smoke test do backend."""
import base64
import json
import os
import time
from http.client import HTTPException
from pathlib import Path
from urllib.parse import quote
from urllib.request import Request, urlopen

BACKEND = "http://127.0.0.1:" + os.getenv("MOBER_PORT", "8080")
PROM = "http://127.0.0.1:" + os.environ["MOBER_PROMETHEUS_PORT"]
GRAFANA = "http://127.0.0.1:" + os.environ["MOBER_GRAFANA_PORT"]
AUTH = base64.b64encode(
    f"{os.environ['GRAFANA_USER']}:{os.environ['GRAFANA_PASSWORD']}".encode()
).decode()


def get(base, path, raw=False):
    headers = {"Authorization": "Basic " + AUTH} if base == GRAFANA else {}
    try:
        with urlopen(Request(base + path, headers=headers), timeout=5) as response:
            return response.read() if raw else json.load(response)
    except (OSError, HTTPException, ValueError) as error:
        raise RuntimeError(f"{base}{path}: {error}") from error


DASHBOARD = Path(__file__).resolve().parents[1] / "observability/grafana/dashboards/mober-slo-dashboard.json"
ALERTS = {"MoberBackendDown", "MoberHighServerErrorRate", "MoberAvailabilitySlowP95"}


def check_rules(groups):
    healthy = {rule["name"] for group in groups for rule in group["rules"]
               if rule.get("type") == "alerting" and rule.get("health") == "ok"}
    missing = ALERTS - healthy
    if missing:
        raise RuntimeError("Alertas ausentes ou com erro: " + ", ".join(sorted(missing)))


def check_datasource(source):
    if (source.get("type") != "prometheus" or not source.get("uid")
            or source.get("url", "").rstrip("/") != "http://prometheus:9090"
            or source.get("isDefault") is not True):
        raise RuntimeError("Datasource Prometheus inválida ou não predefinida")
    return source["uid"]


def check_dashboard(dashboard, uid):
    expected = json.loads(DASHBOARD.read_text(encoding="utf-8"))
    panels = {panel.get("id"): panel for panel in dashboard["panels"]}
    for reference in expected["panels"]:
        panel = panels.get(reference["id"], {})
        targets = panel.get("targets", [])
        expressions = {target.get("expr") for target in targets if not target.get("hide")}
        required = {target["expr"] for target in reference["targets"]}
        if not required or not required <= expressions:
            raise RuntimeError(f"Queries em falta ou alteradas: {reference['title']}")
        for item in [panel, *targets]:
            source = item.get("datasource")
            if source and source not in (uid, "Prometheus") and not (
                    isinstance(source, dict) and source.get("uid") == uid):
                raise RuntimeError(f"Datasource incorreta: {reference['title']}")


def check():
    if b"jvm_memory_used_bytes" not in get(BACKEND, "/actuator/prometheus", raw=True):
        raise RuntimeError("Actuator sem métricas JVM")
    get(PROM, "/-/ready", raw=True)
    # O histórico persistente pode conter um up=1 anterior ao deploy.
    targets = get(PROM, "/api/v1/targets?state=active")["data"]["activeTargets"]
    if not any(t["labels"].get("job") == "mober-backend" and t["health"] == "up"
               for t in targets):
        raise RuntimeError("Prometheus sem scrape ativo do backend")
    if get(GRAFANA, "/api/health")["database"] != "ok":
        raise RuntimeError("Base de dados do Grafana indisponível")
    dashboard = get(GRAFANA, "/api/dashboards/uid/mober-golden-signals")["dashboard"]
    uid = check_datasource(get(GRAFANA, "/api/datasources/name/Prometheus"))
    check_dashboard(dashboard, uid)
    check_rules(get(PROM, "/api/v1/rules?type=alert")["data"]["groups"])
    # Confirmar que o Grafana consegue consultar as métricas através da datasource.
    query = quote('up{job="mober-backend"}')
    data = get(GRAFANA, f"/api/datasources/proxy/uid/{uid}/api/v1/query?query={query}")
    if not any(row["value"][1] == "1" for row in data["data"]["result"]):
        raise RuntimeError("Grafana sem dados do backend no Prometheus")


if __name__ == "__main__":
    deadline = time.monotonic() + 150
    while True:
        try:
            check()
            print("Actuator, Prometheus e dashboard do Grafana operacionais.")
            break
        except RuntimeError as error:
            if time.monotonic() >= deadline:
                raise SystemExit(f"Monitorização indisponível: {error}") from error
            print(f"A aguardar monitorização: {error}", flush=True)
            time.sleep(5)
