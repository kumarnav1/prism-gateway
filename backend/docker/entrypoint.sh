#!/usr/bin/env bash
# Starts both mock providers (restarted automatically if they exit), then the gateway in the foreground.
# The mocks bind to 127.0.0.1 only: they are invisible outside the container (the platform must route
# public traffic to the gateway on $PORT), and failure injection goes through the gateway's admin chaos proxy.
set -euo pipefail

run_mock() {  # name port
  while true; do
    python3 /app/docker/run_mock.py "$2" "$1" >/dev/null || true   # loopback only (see run_mock.py)
    echo "[entrypoint] mock $1 exited; restarting in 1s" >&2
    sleep 1
  done
}

run_mock alpha 9001 &
run_mock beta 9002 &

exec java -jar /app/prism-gateway.jar
