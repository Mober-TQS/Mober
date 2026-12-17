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
  echo "Define GRAFANA_PASSWORD com um valor diferente de admin." >&2
  exit 1
fi

# O Compose não deteta alterações ao conteúdo dos bind mounts. Incluímos também
# a identidade das pastas porque um checkout pode substituir o diretório montado.
config_hash() {
  {
    stat -c '%d:%i' "$@"
    find "$@" -type f -print0 | LC_ALL=C sort -z | xargs -0 -r sha256sum
  } | sha256sum | cut -d ' ' -f 1
}

MOBER_PROMETHEUS_CONFIG_HASH=$(config_hash observability/prometheus)
MOBER_GRAFANA_CONFIG_HASH=$(config_hash observability/grafana/{provisioning,dashboards})
export MOBER_PROMETHEUS_CONFIG_HASH MOBER_GRAFANA_CONFIG_HASH

compose=(docker compose -p "$project")
"${compose[@]}" config -q
"${compose[@]}" pull backend simulator prometheus grafana
"${compose[@]}" up -d --no-build database broker backend simulator
"${compose[@]}" up -d --no-build --no-deps prometheus grafana
