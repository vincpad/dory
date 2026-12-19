#!/usr/bin/env bash
# Smoke checks against the running dev stack (make dev).
# Phase 0: service health. Later phases add users, projects, tasks, /api/parse.
set -euo pipefail

PB_URL="${PB_URL:-http://127.0.0.1:8090}"
NTFY_URL="${NTFY_URL:-http://127.0.0.1:8091}"

fail() { echo "FAIL: $*" >&2; exit 1; }
ok() { echo "ok   $*"; }

code=$(curl -fsS "$PB_URL/api/health" | jq -r '.code') || fail "pocketbase unreachable at $PB_URL"
[[ "$code" == "200" ]] || fail "pocketbase health code=$code"
ok "pocketbase /api/health"

curl -fsS "$PB_URL/" | grep -q '<html' || fail "pocketbase does not serve pb_public"
ok "pocketbase serves pb_public"

healthy=$(curl -fsS "$NTFY_URL/v1/health" | jq -r '.healthy') || fail "ntfy unreachable at $NTFY_URL"
[[ "$healthy" == "true" ]] || fail "ntfy unhealthy"
ok "ntfy /v1/health"

echo "smoke: all checks passed"
