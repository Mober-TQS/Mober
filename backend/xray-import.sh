#!/usr/bin/env bash
set -euo pipefail

# Importa os ficheiros .feature para o Xray e mostra a tag @TEST_SCRUM-XX de cada cenário.
# Uso: ./backend/xray-import.sh [PROJECT_KEY] [nome.feature]

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
FEATURES_DIR="$SCRIPT_DIR/src/test/resources/features"
PROJECT_KEY="${1:-SCRUM}"
XRAY_URL="https://xray.cloud.getxray.app/api/v2"

if (( $# > 2 )); then
	echo "Uso: $0 [PROJECT_KEY] [nome.feature]" >&2
	exit 1
fi

if (( $# == 2 )); then
	if [[ ! "$2" =~ ^[[:alnum:]_-]+[.]feature$ || ! -f "$FEATURES_DIR/$2" || -L "$FEATURES_DIR/$2" ]]; then
		echo "Indica um ficheiro .feature válido da pasta de testes." >&2
		exit 1
	fi
fi

for cmd in curl zip python3; do
	if ! command -v "$cmd" >/dev/null 2>&1; then
		echo "Erro: comando '$cmd' não encontrado." >&2
		exit 1
	fi
done

if [[ ! -d "$FEATURES_DIR" ]]; then
	echo "Erro: pasta de features não encontrada em $FEATURES_DIR" >&2
	exit 1
fi

if [[ -z "${XRAY_CLIENT_ID:-}" ]]; then
	read -rs -p "Xray Client ID: " XRAY_CLIENT_ID
	echo
fi
if [[ -z "${XRAY_CLIENT_SECRET:-}" ]]; then
	read -rs -p "Xray Client Secret: " XRAY_CLIENT_SECRET
	echo
fi

TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT

# Autenticar na API do Xray usando Python para serializar JSON em segurança
AUTH_PAYLOAD="$(XRAY_CLIENT_ID="$XRAY_CLIENT_ID" XRAY_CLIENT_SECRET="$XRAY_CLIENT_SECRET" python3 -c '
import json, os
print(json.dumps({"client_id": os.environ["XRAY_CLIENT_ID"], "client_secret": os.environ["XRAY_CLIENT_SECRET"]}))
')"

TOKEN="$(printf '%s' "$AUTH_PAYLOAD" \
	| curl -sS --fail-with-body -H "Content-Type: application/json" --data @- "$XRAY_URL/authenticate" \
	| tr -d '"')"

# Empacotar apenas os .feature e importar no Xray
if (( $# == 2 )); then
	(cd "$FEATURES_DIR" && zip -q "$TMP_DIR/features.zip" "$2")
else
	(cd "$FEATURES_DIR" && zip -qr "$TMP_DIR/features.zip" . -i '*.feature')
fi

IMPORT_RESPONSE="$(curl -sS --fail-with-body \
	-H "Authorization: Bearer $TOKEN" \
	-F "file=@$TMP_DIR/features.zip" \
	"$XRAY_URL/import/feature?projectKey=$PROJECT_KEY")"

KEYS="$(IMPORT_RESPONSE="$IMPORT_RESPONSE" python3 -c '
import json, os, sys
data = json.loads(os.environ["IMPORT_RESPONSE"])
errors = data.get("errors") or []
if errors:
    print("Erros devolvidos pelo Xray:", errors, file=sys.stderr)
    sys.exit(1)
tests = data.get("updatedOrCreatedTests") or []
print(";".join(t["key"] for t in tests))
')"

if [[ -z "$KEYS" ]]; then
	echo "Nenhum Test criado ou atualizado."
	exit 0
fi

echo "Chaves devolvidas pelo Xray: $KEYS"

# Exportar os cenários para mapear cada @TEST_SCRUM-XX ao respetivo título
EXPORT_FILE="$TMP_DIR/export.out"
curl -sS --fail-with-body \
	-H "Authorization: Bearer $TOKEN" \
	"$XRAY_URL/export/cucumber?keys=$KEYS" \
	-o "$EXPORT_FILE"

EXPORT_FILE="$EXPORT_FILE" python3 -c '
import os, re, zipfile

path = os.environ["EXPORT_FILE"]
if zipfile.is_zipfile(path):
    with zipfile.ZipFile(path) as zf:
        contents = [zf.read(name).decode("utf-8") for name in sorted(zf.namelist())]
else:
    with open(path, encoding="utf-8") as fh:
        contents = [fh.read()]

print("\nTags @TEST_... atribuídas pelo Xray:\n")
for text in contents:
    pending_tag = None
    for line in text.splitlines():
        stripped = line.strip()
        m_tag = re.search(r"(@TEST_[A-Z0-9]+-\d+)", stripped)
        if m_tag:
            pending_tag = m_tag.group(1)
            continue
        m_scen = re.match(r"^(?:Scenario Outline|Scenario|Cenário|Esquema do Cenário):\s*(.+)$", stripped)
        if m_scen and pending_tag:
            print(f"  {pending_tag:<18} -> {m_scen.group(1)}")
            pending_tag = None
'

echo
echo "Copia cada @TEST_... para cima do respetivo cenário nos ficheiros .feature e faz commit."
