#!/usr/bin/env bash
# Levanta el Gateway REAL (repo hermes-pocket-gateway) contra un Hermes simulado y ejecuta las pruebas
# de integración del cliente. No toca el código del Gateway ni usa secretos reales: el token, la clave
# interna y la base de datos son de usar y tirar y viven solo en este proceso.
#
#   scripts/gateway-e2e/run.sh            # ejecuta las pruebas
#   GATEWAY_REPO=/ruta/a/hermes-pocket-gateway scripts/gateway-e2e/run.sh
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/../.." && pwd)"
GATEWAY_REPO="${GATEWAY_REPO:-$ROOT/../hermes-pocket-gateway}"
PY="$GATEWAY_REPO/backend/.venv/bin/python"
[ -x "$PY" ] || { echo "No encuentro $PY (crea el venv del Gateway: ver backend/README.md)"; exit 1; }

HERMES_PORT="${HERMES_PORT:-18642}"
GATEWAY_PORT="${GATEWAY_PORT:-18080}"
WORK="$(mktemp -d)"
PIDS=()
cleanup() { for p in "${PIDS[@]:-}"; do kill "$p" 2>/dev/null || true; done; rm -rf "$WORK"; }
trap cleanup EXIT

TOKEN="$("$PY" -c 'import secrets; print(secrets.token_urlsafe(24))')"
INTERNAL_KEY="$("$PY" -c 'import secrets; print(secrets.token_urlsafe(24))')"
HASH="$(cd "$GATEWAY_REPO/backend" && TOKEN="$TOKEN" "$PY" -c 'import os; from agentia_gateway.auth import hash_token; print(hash_token(os.environ["TOKEN"]))')"

"$PY" "$HERE/fake_hermes.py" "$HERMES_PORT" & PIDS+=($!)
(cd "$GATEWAY_REPO/backend" && \
  GATEWAY_HERMES_URL="http://127.0.0.1:$HERMES_PORT" GATEWAY_DEVICE_TOKEN_HASHES="$HASH" \
  GATEWAY_INTERNAL_KEY="$INTERNAL_KEY" GATEWAY_DB_PATH="$WORK/gateway.db" GATEWAY_TOOL_TIMEOUT=20 \
  exec "$PY" -m uvicorn agentia_gateway.app:create_app --factory --host 127.0.0.1 --port "$GATEWAY_PORT" --log-level warning) & PIDS+=($!)

for _ in $(seq 1 50); do
  curl -fs "http://127.0.0.1:$GATEWAY_PORT/health" >/dev/null 2>&1 && break
  sleep 0.2
done
curl -fs "http://127.0.0.1:$GATEWAY_PORT/health" >/dev/null || { echo "El Gateway no arrancó"; exit 1; }

cd "$ROOT"
export JAVA_HOME="${JAVA_HOME:-$HOME/.local/jdk-17}"
GATEWAY_URL="http://127.0.0.1:$GATEWAY_PORT" GATEWAY_TOKEN="$TOKEN" GATEWAY_INTERNAL_KEY="$INTERNAL_KEY" \
  FAKE_HERMES_URL="http://127.0.0.1:$HERMES_PORT" \
  ./gradlew :feature-chat:cleanTest :feature-chat:testDebugUnitTest --tests '*GatewayIntegrationTest*' -i "$@"
