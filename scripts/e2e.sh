#!/usr/bin/env bash
# Playwright end-to-end tests against the running dev stack (make dev).
# Runs in the official Playwright image on the compose network; a temporary
# superuser creates one throw-away user per test, then is deleted.
set -euo pipefail
cd "$(dirname "$0")/.."

PW_VERSION=$(sed -n 's/.*"@playwright\/test": "\([0-9.]*\)".*/\1/p' web/package.json)
PW_IMAGE="mcr.microsoft.com/playwright:v${PW_VERSION}-noble"
COMPOSE=(docker compose -f compose.yml -f compose.dev.yml)
PB_EXEC=("${COMPOSE[@]}" exec -T pocketbase /pb/todo-server --dir=/pb/pb_data)
# The browser shares the PocketBase container's network namespace and reaches
# it as http://localhost:8090: localhost is a secure context, which service
# workers and Web Push require (http://pocketbase:8090 would not be).
PB_CONTAINER=$("${COMPOSE[@]}" ps -q pocketbase)

curl -fsS http://127.0.0.1:8090/api/health >/dev/null || { echo "Stack not running: make dev" >&2; exit 1; }

SU_EMAIL="e2e-$(date +%s)$RANDOM@example.test"
SU_PASSWORD="e2e-$(od -An -N12 -tx1 /dev/urandom | tr -d ' \n')"
cleanup() { "${PB_EXEC[@]}" superuser delete "$SU_EMAIL" >/dev/null 2>&1 || true; }
trap cleanup EXIT
"${PB_EXEC[@]}" superuser upsert "$SU_EMAIL" "$SU_PASSWORD" >/dev/null

# Dependencies for the Linux image live in their own volume (not the host's
# node_modules, nor the Alpine one used by make test-web).
docker run --rm --init --ipc=host \
  --network "container:$PB_CONTAINER" \
  -v "$PWD":/repo -w /repo/web \
  -v todo-web-nm-pw:/repo/web/node_modules \
  -v todo-npm-cache:/root/.npm \
  -e PB_URL=http://localhost:8090 \
  -e SU_EMAIL="$SU_EMAIL" -e SU_PASSWORD="$SU_PASSWORD" \
  -e SCREENSHOT_PATH=test-results/today.png \
  -e CI="${CI:-}" \
  "$PW_IMAGE" \
  sh -c '../scripts/web-deps.sh && npx playwright test "$@"' -- "$@"
