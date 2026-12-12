#!/usr/bin/env python3
"""How a team's application calls Prism with its virtual key (no SDK needed: Python stdlib only).

    PRISM_KEY=prism-sk-search-1a2b3c python3 examples/team_client.py
    PRISM_KEY=<your real-* key> PRISM_MODEL=real-auto python3 examples/team_client.py "Explain CAP theorem briefly"

Prism is OpenAI-compatible, so the official OpenAI SDKs work too: point base_url at Prism and use the
virtual key as the api_key (see README "Use your key from code").
"""
import json
import os
import sys
import time
import urllib.error
import urllib.request

BASE_URL = os.environ.get("PRISM_BASE_URL", "http://localhost:8080/v1")
KEY = os.environ.get("PRISM_KEY")
MODEL = os.environ.get("PRISM_MODEL", "fast")
PROMPT = sys.argv[1] if len(sys.argv) > 1 else "What is a message queue and when should I use one?"


def request(path, body=None):
    req = urllib.request.Request(
        BASE_URL + path,
        data=json.dumps(body).encode() if body is not None else None,
        headers={"Authorization": f"Bearer {KEY}", "Content-Type": "application/json"},
        method="POST" if body is not None else "GET",
    )
    return urllib.request.urlopen(req, timeout=120)


def show_headers(resp):
    for h in ("x-prism-provider", "x-prism-cache", "x-prism-fallback", "x-prism-cost-usd", "x-prism-route",
              "x-prism-cache-similarity", "x-ratelimit-remaining"):
        if resp.headers.get(h) is not None:
            print(f"  {h}: {resp.headers.get(h)}")


def main():
    if not KEY:
        sys.exit("Set PRISM_KEY to your team's virtual key, e.g. PRISM_KEY=prism-sk-search-1a2b3c")

    print(f"== Models this key may use ({BASE_URL}/models)")
    with request("/models") as r:
        print("  ", [m["id"] for m in json.load(r)["data"]])

    print(f"\n== Non-streaming: model={MODEL}")
    try:
        t0 = time.time()
        with request("/chat/completions", {"model": MODEL, "messages": [{"role": "user", "content": PROMPT}]}) as r:
            body = json.load(r)
            show_headers(r)
        print(f"  usage: {body['usage']}  ({time.time() - t0:.2f}s)")
        print("  answer:", body["choices"][0]["message"]["content"])
    except urllib.error.HTTPError as e:
        print(f"  HTTP {e.code}: {json.loads(e.read())['error']}")
        return

    print(f"\n== Same prompt again (semantic cache: expect x-prism-cache: hit, cost 0)")
    with request("/chat/completions", {"model": MODEL, "messages": [{"role": "user", "content": PROMPT}]}) as r:
        show_headers(r)

    print(f"\n== Streaming: tokens printed as they arrive")
    print("  ", end="", flush=True)
    with request("/chat/completions", {"model": MODEL, "stream": True,
                                       "messages": [{"role": "user", "content": "Say hello in five different languages."}]}) as r:
        show_headers(r)
        print("  ", end="", flush=True)
        for raw in r:
            line = raw.decode().strip()
            if not line.startswith("data: "):
                continue
            data = line[6:]
            if data == "[DONE]":
                break
            chunk = json.loads(data)
            if "error" in chunk:
                print("\n  stream error:", chunk["error"])
                break
            delta = (chunk.get("choices") or [{}])[0].get("delta", {}).get("content")
            if delta:
                print(delta, end="", flush=True)
    print("\n\nDone. See your usage: Team portal (http://localhost:4200, Team tab) or GET /v1/me/usage")


if __name__ == "__main__":
    main()
