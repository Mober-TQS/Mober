"""Verifica a monitorização local no runner após o smoke test do backend."""
import base64
import json
import os
import time
from http.client import HTTPException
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
    if len(dashboard["panels"]) < 4:
        raise RuntimeError("Dashboard incompleto")
    uid = get(GRAFANA, "/api/datasources/name/Prometheus")["uid"]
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
