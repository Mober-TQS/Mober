#!/usr/bin/env bash
set -euo pipefail

# A sincronização só pode remover ficheiros na cópia de observability do staging.
command -v rsync >/dev/null || { echo "Falta rsync no runner"; exit 1; }
DEST="$HOME/mober-staging/observability"
test ! -L "$HOME/mober-staging" && test ! -L "$DEST" || exit 1
test -s staging/observability/prometheus/prometheus.yml
test -s staging/observability/grafana/dashboards/mober-slo-dashboard.json
SCENARIO=simulator/src/main/resources/scenarios/mober.yml
install -D -m 644 staging/docker-compose.yml "$HOME/mober-staging/docker-compose.yml"
install -D -m 644 "staging/$SCENARIO" "$HOME/mober-staging/$SCENARIO"
rsync -r --checksum --delete-delay staging/observability/ "$DEST/"
