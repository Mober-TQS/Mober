#!/usr/bin/env bash
# PostgreSQL e simulador descartáveis para os ensaios locais.
set -euo pipefail
mode=${1:-ride}
if [[ "$mode" != ride && "$mode" != progressive && "$mode" != spike ]]; then
  echo "Uso: $0 [ride|progressive|spike]" >&2
  exit 2
fi
cd "$(dirname "$0")/../.."
(cd backend && ./mvnw -q -DskipTests package)
work=$(mktemp -d)
export MOBER_CONTAINER_PREFIX="mober-k6-${work##*.}"
export MOBER_JWT_SECRET="$(openssl rand -hex 48)"
export DB_USER=mober
export DB_PASSWORD="$(openssl rand -hex 16)"
export MOBER_ADMIN_EMAIL="" MOBER_ADMIN_PASSWORD="" IMAGE_TAG=latest
if [[ "$mode" == spike ]]; then
  MOBER_ADMIN_EMAIL=admin-k6@mober.test
  MOBER_ADMIN_PASSWORD=$(openssl rand -hex 24)
fi
cat > "$work/isolated.yml" <<'YAML'
services:
  database:
    ports: !reset []
    volumes: !override
      - type: tmpfs
        target: /var/lib/postgresql/data
  backend:
    volumes:
      - ./backend/target/mober-backend-0.0.1-SNAPSHOT.jar:/app/app.jar:ro
    ports: !override ["127.0.0.1::8080"]
  broker:
    ports: !reset []
YAML
stack=(docker compose --env-file /dev/null -p "${MOBER_CONTAINER_PREFIX,,}" -f docker-compose.yml -f "$work/isolated.yml")
cleanup() {
  "${stack[@]}" down
  rm -f "$work/isolated.yml"
  rmdir "$work"
}
trap cleanup EXIT
"${stack[@]}" up -d --no-build --pull never backend simulator
url="http://$("${stack[@]}" port backend 8080)"
for _ in {1..60}; do
  if curl -fs "$url/api/status" >/dev/null; then break; fi
  sleep 1
done
curl -fsS "$url/api/status"
# O endpoint de estado responde antes do carregamento do cenário e da primeira telemetria.
sql=("${stack[@]}" exec -T database psql -v ON_ERROR_STOP=1 -U mober -d mober)
for _ in {1..45}; do
  ready=$("${sql[@]}" -Atc "SELECT count(*) FROM bicycle WHERE fleet_id='mober-bike-0001' AND battery_percent>=75 AND battery_updated_at IS NOT NULL AND (SELECT count(*) FROM bicycle)>=20")
  if [[ "$ready" == 1 ]]; then break; fi
  sleep 1
done
if [[ "$ready" != 1 ]]; then echo "Cenário ou telemetria indisponível" >&2; exit 1; fi
if [[ "$mode" == spike ]]; then
  results=$(mktemp -d ../SCRUM-368-spike.XXXXXXXX)
  echo "Resultados em $results"
  # A bicicleta 0005 arranca a 100% e permite repor o valor inteiro no teardown.
  ADMIN_EMAIL="$MOBER_ADMIN_EMAIL" ADMIN_PASSWORD="$MOBER_ADMIN_PASSWORD" \
    BASE_URL="$url" TEST_BIKE=mober-bike-0005 \
    k6 run -q --no-usage-report \
      --out "csv=$results/metrics.csv.gz" performance/k6/slo-spike-stress.js \
      2>&1 | tee "$results/spike.log"
  exit 0
fi
if [[ "$mode" == progressive ]]; then
  results=$(mktemp -d ../SCRUM-368-progressive.XXXXXXXX)
  echo "Resultados em $results"
  for vus in 25 50 100 150; do
    echo "A testar $vus VUs"
    k6 run -q --include-system-env-vars=false --no-usage-report \
      -e BASE_URL="$url" -e STEP_VUS="$vus" \
      performance/k6/slo-progressive.js 2>&1 | tee "$results/$vus.log"
  done
  exit 0
fi
# O cenário padrão tem quatro bicicletas no Fórum. Ajustar só a BD temporária.
"${sql[@]}" <<'SQL'
UPDATE hub SET capacity = (SELECT count(*) FROM bicycle WHERE current_hub_id = hub.id)
WHERE identifier = 'hub-forum';
SQL
k6 run -q --no-usage-report -e BASE_URL="$url" -e TEST_BIKE=mober-bike-0001 \
  -e FULL_HUB=hub-forum performance/k6/slo-ride.js
