#!/bin/sh
# Installs web dependencies only when package-lock.json changed since the last
# install into this node_modules (a Docker volume per image). Run from web/.
set -eu
hash=$(sha1sum package-lock.json | cut -d' ' -f1)
stamp=node_modules/.lock-hash
if [ "$(cat "$stamp" 2>/dev/null)" != "$hash" ]; then
  npm ci --no-audit --no-fund --loglevel=error
  echo "$hash" > "$stamp"
fi
