#!/usr/bin/env bash
# Starts the whole Prism stack locally: Postgres (docker), both mock providers, the gateway and the console.
#   bash scripts/start-local.sh            # mocks on 9001/9002
#   ALPHA_PORT=19001 BETA_PORT=19002 bash scripts/start-local.sh   # if 9001/9002 are taken
# Stop everything with Ctrl+C. Logs go to .local-logs/.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
ALPHA_PORT="${ALPHA_PORT:-9001}"
BETA_PORT="${BETA_PORT:-9002}"
LOGS="$ROOT/.local-logs"
mkdir -p "$LOGS"

port_busy() { (exec 3<>/dev/tcp/127.0.0.1/"$1") 2>/dev/null; }
for p in "$ALPHA_PORT" "$BETA_PORT" 8080 4200; do
  if port_busy "$p"; then
    echo "Port $p is already in use. Stop whatever runs there, or pick other mock ports (ALPHA_PORT/BETA_PORT)." >&2
    exit 1
  fi
done

echo "1/5 Postgres (docker compose)…"
(cd "$ROOT" && docker compose up -d postgres >/dev/null)

echo "2/5 Building the gateway jar (first run takes a minute)…"
(cd "$ROOT/backend" && ./mvnw -q -DskipTests package)

PIDS=()
cleanup() { echo; echo "Stopping…"; kill "${PIDS[@]}" 2>/dev/null || true; wait 2>/dev/null || true; }
trap cleanup EXIT INT TERM

echo "3/5 Mock providers alpha :$ALPHA_PORT, beta :$BETA_PORT…"
python3 "$ROOT/mock/mock_provider.py" --port "$ALPHA_PORT" --name alpha >"$LOGS/alpha.log" 2>&1 & PIDS+=($!)
python3 "$ROOT/mock/mock_provider.py" --port "$BETA_PORT" --name beta >"$LOGS/beta.log" 2>&1 & PIDS+=($!)

echo "4/5 Gateway :8080 (loads .env if present, e.g. OPENROUTER_API_KEY)…"
if [ -f "$ROOT/.env" ]; then set -a; . "$ROOT/.env"; set +a; fi
# `neon init` / `neon env pull` write the cloud database URL into .env as DATABASE_URL. Local runs must keep
# using the local Docker Postgres, so ignore it unless explicitly asked: USE_NEON=1 bash scripts/start-local.sh
if [ "${USE_NEON:-0}" = "1" ]; then
  export DATABASE_URL="${DATABASE_URL_UNPOOLED:-$DATABASE_URL}"   # direct (non-pooled) endpoint for HikariCP
  echo "    using the Neon database (USE_NEON=1)"
else
  unset DATABASE_URL DATABASE_URL_UNPOOLED
fi
export PRISM_ALPHA_URL="http://127.0.0.1:$ALPHA_PORT/v1" PRISM_ALPHA_ADMIN_URL="http://127.0.0.1:$ALPHA_PORT/admin/config"
export PRISM_BETA_URL="http://127.0.0.1:$BETA_PORT/v1"  PRISM_BETA_ADMIN_URL="http://127.0.0.1:$BETA_PORT/admin/config"
(cd "$ROOT/backend" && exec java -jar target/prism-gateway.jar) >"$LOGS/gateway.log" 2>&1 & PIDS+=($!)

echo "5/5 Console :4200…"
[ -d "$ROOT/frontend/node_modules" ] || (cd "$ROOT/frontend" && npm ci --silent)
(cd "$ROOT/frontend" && exec npx ng serve --port 4200) >"$LOGS/frontend.log" 2>&1 & PIDS+=($!)

printf "Waiting for the gateway"
for _ in $(seq 1 120); do
  curl -s http://localhost:8080/health/ready 2>/dev/null | grep -q '"status":"ok"' && break
  printf "."; sleep 1
done
echo
curl -s http://localhost:8080/health/ready; echo
cat <<MSG

Prism is up.
  Console : http://localhost:4200   (Team tab: demo key buttons · Admin tab: token prism-admin-dev-token)
  Gateway : http://localhost:8080   (OpenAI-compatible: POST /v1/chat/completions)
  Logs    : $LOGS
Press Ctrl+C to stop everything.
MSG
wait
