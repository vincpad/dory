#!/usr/bin/env bash
# Seed development data into the running dev stack (idempotent).
# Users: alice@example.com / bob@example.com, password "password123" by default.
set -euo pipefail
cd "$(dirname "$0")/.."

docker compose -f compose.yml -f compose.dev.yml exec -T pocketbase \
  /pb/todo-server seed --dir=/pb/pb_data "$@"
