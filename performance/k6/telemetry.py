"""Passa uma mudança de bateria do simulador local ao k6 sem publicar mensagens MQTT."""
import json
from decimal import Decimal, ROUND_DOWN
import subprocess
from pathlib import Path


def main():
    directory = Path(__file__).resolve().parent
    command = ["docker", "compose", "exec", "-T", "broker", "mosquitto_sub",
               "-t", "fleet/+/vehicles/+/telemetry", "-W", "45", "-R", "-C", "100"]
    previous = {}
    with subprocess.Popen(command, cwd=directory.parents[1], stdout=subprocess.PIPE, text=True) as subscriber:
        try:
            for line in subscriber.stdout:
                event = json.loads(line, parse_float=Decimal)
                bike = event["vehicleId"]
                data = event["data"]
                battery = float(Decimal(data["batteryPercent"]).quantize(Decimal("0.01"), rounding=ROUND_DOWN))
                before = previous.get(bike)
                previous[bike] = battery
                if before is None or before == battery or battery < 75 or not data.get("hubId"):
                    continue
                sample = {"bike": bike, "battery": battery, "hub": data["hubId"], "time": event["timestamp"]}
                break
            else:
                raise SystemExit("Nenhuma mudança de bateria elegível em 45 s. Verifica o simulador.")
        finally:
            subscriber.terminate()
    return subprocess.call(["k6", "run", "--no-usage-report", "-e", "BASE_URL=http://localhost:8080",
                            "-e", "SAMPLE=" + json.dumps(sample), str(directory / "slo-telemetry.js")])


if __name__ == "__main__":
    raise SystemExit(main())
