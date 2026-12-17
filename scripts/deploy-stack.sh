#!/usr/bin/env bash
set -euo pipefail

project=${1:?Indica o projeto Docker Compose}
case "$project" in
  mober-staging) cd "$HOME/mober-staging" ;;
  mober) ;;
  *) echo "Projeto Docker Compose inválido" >&2; exit 1 ;;
esac

# Falhar antes de alterar os serviços se faltarem os secrets do environment.
: "${GRAFANA_USER:?Define GRAFANA_USER no GitHub Environment}"
: "${GRAFANA_PASSWORD:?Define GRAFANA_PASSWORD no GitHub Environment}"
if [[ $GRAFANA_PASSWORD == admin ]]; then
  echo "Define uma password do Grafana diferente de admin." >&2
  exit 1
fi

compose=(docker compose -p "$project")
"${compose[@]}" config -q
"${compose[@]}" pull backend simulator prometheus grafana
"${compose[@]}" up -d --no-build database broker backend simulator
# Recarregar os bind mounts e as regras mesmo quando só mudou a configuração.
"${compose[@]}" up -d --no-build --no-deps --force-recreate prometheus grafana
