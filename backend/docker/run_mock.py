#!/usr/bin/env python3
"""Runs the provided mock provider (mock/mock_provider.py, unchanged) bound to 127.0.0.1 only.

The provided script listens on 0.0.0.0. Inside the deployment container that made the mocks reachable from
outside and let the hosting platform mistake mock port 9001 for the web app's port (it routed public traffic
to the mock). Binding to loopback keeps the mocks private to the container; the gateway reaches them on
127.0.0.1 and exposes failure injection only through its admin-protected chaos proxy.

Usage: python3 run_mock.py <port> <name> [mock_provider.py path]
"""
import importlib.util
import sys
from http.server import ThreadingHTTPServer

port, name = int(sys.argv[1]), sys.argv[2]
path = sys.argv[3] if len(sys.argv) > 3 else "/app/mock/mock_provider.py"

spec = importlib.util.spec_from_file_location("mock_provider", path)
mock = importlib.util.module_from_spec(spec)
spec.loader.exec_module(mock)  # defines Handler and CONFIG; main() is not executed

server = ThreadingHTTPServer(("127.0.0.1", port), mock.Handler)
server.provider_name = name
server.api_key = None
print(f"Mock provider '{name}' on http://127.0.0.1:{port} (loopback only)", flush=True)
server.serve_forever()
