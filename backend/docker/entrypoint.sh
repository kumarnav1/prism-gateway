#!/usr/bin/env bash
# Starts both mock providers (restarted automatically if they exit), then the gateway in the foreground.
# Mock admin ports are only reachable inside the container; the gateway's admin chaos proxy fronts them.
set -euo pipefail

run_mock() {  # name port
  while true; do
    python3 /app/mock/mock_provider.py --port "$2" --name "$1" >/dev/null || true
    echo "[entrypoint] mock $1 exited; restarting in 1s" >&2
    sleep 1
  done
}

run_mock alpha 9001 &
run_mock beta 9002 &

exec java -jar /app/prism-gateway.jar
