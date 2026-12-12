#!/usr/bin/env bash
# Runs the full verification suite against a running gateway and writes the outputs to docs/reports/.
#   GATEWAY=http://localhost:8080 ADMIN_TOKEN=... bash scripts/verify.sh
# Uses only curl + python3. Safe to re-run: every run uses fresh salted prompts.
set -uo pipefail
GATEWAY="${GATEWAY:-http://localhost:8080}"
ADMIN_TOKEN="${ADMIN_TOKEN:-prism-admin-dev-token}"
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="$ROOT/docs/reports"
mkdir -p "$OUT"
admin() { curl -s "$GATEWAY$1" -H "X-Admin-Token: $ADMIN_TOKEN"; }

echo "== Gateway: $GATEWAY"
curl -sf "$GATEWAY/health/ready" || { echo "gateway not ready"; exit 1; }
echo

echo "== 1. Smoke test (run twice: the 2nd run proves salted prompts never collide with earlier runs)"
{ for i in 1 2; do echo "######## smoke run $i"; python3 "$ROOT/scripts/smoke_test.py" --url "$GATEWAY" --key prism-sk-search-1a2b3c --model fast; echo "exit=$?"; done; } | tee "$OUT/smoke_test.txt"

echo "== 2. Load test + usage reconciliation (free-tier key, 10 rpm)"
# make sure the free-tier window is empty so the over-admission check is exact
sleep_needed=$(admin "/admin/logs?key=free-tier&limit=1" | python3 -c "
import json,sys,datetime
it=json.load(sys.stdin)['items']
if not it: print(0)
else:
  t=datetime.datetime.fromisoformat(it[0]['created_at'].replace('Z','+00:00'))
  print(max(0,int(61-(datetime.datetime.now(datetime.timezone.utc)-t).total_seconds())))")
if [ "$sleep_needed" -gt 0 ]; then echo "   waiting ${sleep_needed}s for the free-tier rate-limit window to clear..."; sleep "$sleep_needed"; fi
FROM=$(date -u +%Y-%m-%dT%H:%M:%S.000Z); sleep 1
{ python3 "$ROOT/scripts/load_test.py" --url "$GATEWAY" --key prism-sk-free-7g8h9i --model fast --requests 30 --concurrency 10 --rpm-limit 10
  echo "exit=$?"
  echo
  echo "Usage API for the same key and window (GET /admin/usage?key=prism-sk-free-7g8h9i&from=$FROM):"
  admin "/admin/usage?key=prism-sk-free-7g8h9i&from=$FROM" | python3 -c "
import json,sys
d=json.load(sys.stdin)
print(f\"  accepted requests:   {d['requests']}\")
print(f\"  prompt tokens:       {d['prompt_tokens']}\")
print(f\"  completion tokens:   {d['completion_tokens']}\")
print(f\"  cost_usd:            {d['cost_usd']:.10f} USD\")
print(f\"  rejected (429):      {d['rejected']}\")
print(f\"  errors:              {d['errors']}\")"
} | tee "$OUT/load_test.txt"

echo "== 3. Routing eval (POST /admin/route/eval: production classifier over data/routing_eval.jsonl)"
curl -s -X POST "$GATEWAY/admin/route/eval" -H "X-Admin-Token: $ADMIN_TOKEN" | tee "$OUT/routing_eval_api.json" | python3 -c "
import json,sys
r=json.load(sys.stdin)
print(f\"{'id':10} {'expected':8} {'actual':8} ok  {'baseline':8} score\")
for c in r['cases']:
  print(f\"{c['id']:10} {c['expected']:8} {c['actual']:8} {'✓' if c['correct'] else '✗'}   {c['baseline']:8} {c['score']:.3f}\")
print(f\"\nRouter accuracy: {r['correct']}/{r['total']} = {r['accuracy']*100:.1f}%   Length-only baseline: {r['baseline_correct']}/{r['total']} = {r['baseline_accuracy']*100:.1f}%\")" | tee "$OUT/routing_eval.txt"

echo "== 4. Gateway added latency (20 sequential non-streaming cache-miss requests per key)"
latency_for() {  # key team label
  for i in $(seq 1 20); do
    curl -s -o /dev/null "$GATEWAY/v1/chat/completions" -H "Authorization: Bearer $1" \
      -H 'Content-Type: application/json' -d "{\"model\":\"fast\",\"messages\":[{\"role\":\"user\",\"content\":\"($RANDOM$RANDOM$i) latency probe question about topic $i\"}]}"
  done
  admin "/admin/logs?key=$2&limit=20&status=ok" | LABEL="$3" python3 -c "
import json,sys,statistics,os
it=[e for e in json.load(sys.stdin)['items'] if e['upstream_latency_ms'] is not None and not e['stream']]
tot=sorted(e['latency_ms'] for e in it); up=sorted(e['upstream_latency_ms'] for e in it); ov=sorted(e['latency_ms']-e['upstream_latency_ms'] for e in it)
p=lambda a,q: a[min(len(a)-1,int(len(a)*q))]
print(os.environ['LABEL'], f'samples={len(it)}')
print(f'  total     p50={p(tot,.5)} ms  p95={p(tot,.95)} ms')
print(f'  upstream  p50={p(up,.5)} ms  p95={p(up,.95)} ms')
print(f'  overhead  p50={p(ov,.5)} ms  p95={p(ov,.95)} ms  mean={statistics.mean(ov):.1f} ms')"
}
{ echo "latency_ms = gateway total (auth..log commit); upstream_latency_ms = time inside provider calls; overhead = difference"
  latency_for prism-sk-research-4d5e6f research "research key (semantic cache OFF):"
  latency_for prism-sk-search-1a2b3c search "search key (semantic cache ON: embedding + vector lookup + cache write):"
} | tee "$OUT/latency.txt"

echo "== 5. Provider / alias / cache snapshot"
admin "/admin/cache/stats" > "$OUT/cache_stats.json"
admin "/admin/overview" > "$OUT/overview.json"
echo "Reports written to $OUT"
