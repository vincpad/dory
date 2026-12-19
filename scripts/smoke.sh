#!/usr/bin/env bash
# Smoke checks against the running dev stack (make dev).
# Creates two throw-away users through a temporary superuser, exercises the
# data model and access rules with curl + jq, then deletes everything it made.
# Does not depend on .env.
set -euo pipefail
cd "$(dirname "$0")/.."

PB_URL="${PB_URL:-http://127.0.0.1:8090}"
NTFY_URL="${NTFY_URL:-http://127.0.0.1:8091}"
PB_EXEC=(docker compose -f compose.yml -f compose.dev.yml exec -T pocketbase /pb/todo-server --dir=/pb/pb_data)

fail() { echo "FAIL: $*" >&2; exit 1; }
ok() { echo "ok   $*"; }

uuid() {
  if command -v uuidgen >/dev/null; then uuidgen | tr 'A-Z' 'a-z'; else cat /proc/sys/kernel/random/uuid; fi
}

BODY_FILE=$(mktemp)
STATUS="" BODY=""
# req METHOD PATH TOKEN [JSON]: sets STATUS and BODY.
req() {
  local args=(-sS -X "$1" -o "$BODY_FILE" -w '%{http_code}' -H "Content-Type: application/json")
  [[ -n "$3" ]] && args+=(-H "Authorization: $3")
  [[ -n "${4:-}" ]] && args+=(--data "$4")
  STATUS=$(curl "${args[@]}" "$PB_URL$2")
  BODY=$(cat "$BODY_FILE")
}
expect() { # expect STATUS LABEL
  [[ "$STATUS" == "$1" ]] || fail "$2: expected HTTP $1, got $STATUS: $BODY"
  ok "$2"
}
field() { jq -r "$1" <<<"$BODY"; }

# --- Services -------------------------------------------------------------

req GET /api/health ""
expect 200 "pocketbase /api/health"
curl -fsS "$PB_URL/" | grep -q '<html' || fail "pocketbase does not serve pb_public"
ok "pocketbase serves pb_public"
[[ "$(curl -fsS "$NTFY_URL/v1/health" | jq -r '.healthy')" == "true" ]] || fail "ntfy unhealthy"
ok "ntfy /v1/health"

# --- Setup: temporary superuser and two users -----------------------------

RUN_ID="$(date +%s)$RANDOM"
SU_EMAIL="smoke-$RUN_ID@example.test"
SU_PASS="$(uuid)"
USER_PASS="smoke-$(uuid)"
SU_TOKEN="" A_ID="" B_ID=""

cleanup() {
  set +e
  if [[ -n "$SU_TOKEN" ]]; then
    for id in "$A_ID" "$B_ID"; do
      [[ -n "$id" ]] && req DELETE "/api/collections/users/records/$id" "$SU_TOKEN" \
        && [[ "$STATUS" != "204" ]] && echo "warn: could not delete user $id: $STATUS $BODY" >&2
    done
  fi
  "${PB_EXEC[@]}" superuser delete "$SU_EMAIL" >/dev/null 2>&1
  rm -f "$BODY_FILE"
}
trap cleanup EXIT

"${PB_EXEC[@]}" superuser upsert "$SU_EMAIL" "$SU_PASS" >/dev/null
req POST /api/collections/_superusers/auth-with-password "" "{\"identity\":\"$SU_EMAIL\",\"password\":\"$SU_PASS\"}"
expect 200 "temporary superuser authenticated"
SU_TOKEN=$(field .token)

req POST /api/collections/users/records "" \
  "{\"email\":\"anon-$RUN_ID@example.test\",\"password\":\"$USER_PASS\",\"passwordConfirm\":\"$USER_PASS\"}"
expect 403 "public signup is closed"

create_user() { # create_user NAME -> sets USER_ID
  req POST /api/collections/users/records "$SU_TOKEN" \
    "{\"email\":\"$1-$RUN_ID@example.test\",\"password\":\"$USER_PASS\",\"passwordConfirm\":\"$USER_PASS\",\"name\":\"$1\"}"
  expect 200 "superuser creates user $1"
  USER_ID=$(field .id)
}
login() { # login NAME -> sets TOKEN
  req POST /api/collections/users/auth-with-password "" "{\"identity\":\"$1-$RUN_ID@example.test\",\"password\":\"$USER_PASS\"}"
  expect 200 "$1 logs in"
  TOKEN=$(field .token)
}
create_user a; A_ID=$USER_ID
create_user b; B_ID=$USER_ID
login a; A=$TOKEN
login b; B=$TOKEN

# --- Signup defaults --------------------------------------------------------

req GET "/api/collections/spaces/records?sort=position" "$A"
expect 200 "a lists spaces"
[[ "$(field '[.items[].name] | join(",")')" == "Pro,Perso" ]] || fail "spaces: $BODY"
ok "signup created Pro and Perso"
A_SPACE=$(field '.items[0].id')

req GET "/api/collections/projects/records?filter=(is_inbox=true)" "$A"
[[ "$(field .totalItems)" == "2" ]] || fail "inboxes: $BODY"
ok "signup created one inbox per space"
A_INBOX=$(field '.items[0].id')

# --- Sharing -----------------------------------------------------------------

P=$(uuid)
req POST /api/collections/projects/records "$A" "{\"id\":\"$P\",\"owner_id\":\"$A_ID\",\"name\":\"Smoke partagé\"}"
expect 200 "a creates a project with a client-generated UUID"
[[ "$(field .id)" == "$P" ]] || fail "project id not kept"

req GET "/api/collections/projects/records/$P" "$B"
expect 404 "b cannot see the project before sharing"

req POST /api/collections/project_members/records "$A" "{\"project_id\":\"$P\",\"user_id\":\"$B_ID\",\"role\":\"member\"}"
expect 200 "a shares the project with b"

req GET "/api/collections/projects/records/$P" "$B"
expect 200 "b sees the shared project"

# --- UnifiedPush: b's phone subscribes through the self-hosted ntfy -------------
# Its endpoint is under NTFY_BASE_URL (dev default http://localhost:8091); the
# server delivers encrypted Web Push there through the internal ntfy URL.

NTFY_PUBLIC="${NTFY_BASE_URL:-http://localhost:8091}"
b64url() { base64 | tr '+/' '-_' | tr -d '=\n'; }
UP_TOPIC="up$(openssl rand -hex 6)"
P256DH=$(openssl ecparam -name prime256v1 -genkey -noout | openssl ec -pubout -outform DER 2>/dev/null | tail -c 65 | b64url)
AUTH_SECRET=$(openssl rand 16 | b64url)
req POST /api/collections/devices/records "$B" \
  "{\"user_id\":\"$B_ID\",\"platform\":\"android\",\"handles_reminders\":true,\"web_push\":{\"endpoint\":\"$NTFY_PUBLIC/$UP_TOPIC\",\"keys\":{\"p256dh\":\"$P256DH\",\"auth\":\"$AUTH_SECRET\"}}}"
expect 200 "b registers an Android device with a UnifiedPush endpoint"
req POST /api/collections/devices/records "$B" \
  "{\"user_id\":\"$B_ID\",\"platform\":\"android\",\"web_push\":{\"endpoint\":\"http://pocketbase:8090/api/x\",\"keys\":{\"p256dh\":\"$P256DH\",\"auth\":\"$AUTH_SECRET\"}}}"
expect 400 "push endpoint to an internal URL is rejected"

# --- Tasks -------------------------------------------------------------------

T=$(uuid)
req POST /api/collections/tasks/records "$A" \
  "{\"id\":\"$T\",\"project_id\":\"$P\",\"title\":\"Acheter du pain\",\"due_date\":\"2026-12-20\",\"due_time\":\"09:00\",\"assignee_id\":\"$B_ID\"}"
expect 200 "a creates a shared task assigned to b"
[[ "$(field .priority)/$(field .status)/$(field .timezone)" == "4/open/Europe/Paris" ]] || fail "defaults: $BODY"
ok "task defaults applied (P4, open, Europe/Paris)"

req POST /api/collections/tasks/records "$A" "{\"project_id\":\"$P\",\"parent_id\":\"$T\",\"title\":\"Baguette\"}"
expect 200 "a adds a subtask"
S=$(field .id)

req POST /api/collections/tasks/records "$A" "{\"project_id\":\"$P\",\"parent_id\":\"$S\",\"title\":\"x\"}"
expect 400 "third level is rejected"

req GET "/api/collections/tasks/records?filter=(project_id='$P')" "$B"
[[ "$(field .totalItems)" == "2" ]] || fail "b shared tasks: $BODY"
ok "b reads both shared tasks"

req POST /api/collections/tasks/records "$A" "{\"project_id\":\"$A_INBOX\",\"title\":\"Privé\"}"
expect 200 "a creates a private task"
PRIVATE=$(field .id)

req GET "/api/collections/tasks/records/$PRIVATE" "$B"
expect 404 "b cannot read a's private task"
req POST /api/collections/tasks/records "$B" "{\"project_id\":\"$A_INBOX\",\"title\":\"intrus\"}"
expect 400 "b cannot create a task in a's inbox"
req GET "/api/collections/spaces/records/$A_SPACE" "$B"
expect 404 "b cannot read a's space"

# --- ntfy: sharing notification on the other user's topic ----------------------
# The assignment above (a -> b) is published to todo-<b's id>, readable only
# with the server token (deny-all for everyone else).

NTFY_DEV_TOKEN="${DEV_NTFY_TOKEN:-tk_devonlynotasecret000000000000}"
[[ "$(curl -s -o /dev/null -w '%{http_code}' "$NTFY_URL/todo-$B_ID/json?poll=1")" == "403" ]] \
  || fail "ntfy topic readable without credentials"
ok "ntfy denies anonymous access"
ntfy_msg=""
for _ in $(seq 1 20); do
  ntfy_msg=$(curl -s -H "Authorization: Bearer $NTFY_DEV_TOKEN" "$NTFY_URL/todo-$B_ID/json?poll=1" \
    | jq -rs 'map(select(.event == "message")) | map(.title + " / " + .message) | join("\n")')
  [[ "$ntfy_msg" == *"vous a assigné une tâche"* ]] && break
  sleep 0.5
done
[[ "$ntfy_msg" == *"a vous a assigné une tâche / « Acheter du pain » dans Smoke partagé"* ]] \
  || fail "assignment not published on b's ntfy topic: '$ntfy_msg'"
ok "b's ntfy topic received the assignment"
[[ "$(curl -s -H "Authorization: Bearer $NTFY_DEV_TOKEN" "$NTFY_URL/todo-$A_ID/json?poll=1" | jq -rs 'map(select(.title|test("assigné")?)) | length')" == "0" ]] \
  || fail "the author must not be notified"
ok "a (author) got no notification"

up_msg=""
for _ in $(seq 1 20); do
  up_msg=$(curl -s "$NTFY_URL/$UP_TOPIC/json?poll=1" | jq -rs 'map(select(.event == "message")) | .[0].encoding // ""')
  [[ -n "$up_msg" ]] && break
  sleep 0.5
done
[[ "$up_msg" == "base64" ]] || fail "no encrypted UnifiedPush message on b's phone topic"
ok "b's phone topic received an encrypted Web Push message"

# --- Completions ---------------------------------------------------------------

C='{"task_id":"'$T'","occurrence_date":"2026-12-20","completed_by":"'$B_ID'"}'
req POST /api/collections/completions/records "$B" "$C"
expect 200 "b completes the occurrence"
req POST /api/collections/completions/records "$B" "$C"
expect 400 "completing the same occurrence twice is rejected"

# --- Recurrence: complete a monthly task twice ------------------------------------
# Dates far in the future keep the check independent of today's date.

M=$(uuid)
req POST /api/collections/tasks/records "$A" \
  "{\"id\":\"$M\",\"project_id\":\"$P\",\"title\":\"Relever le compteur\",\"due_date\":\"2099-01-31\",\"rrule\":\"FREQ=MONTHLY;BYMONTHDAY=-1\"}"
expect 200 "a creates a monthly task (last day of the month)"

req POST "/api/tasks/$M/complete" "$B" '{}'
expect 200 "b completes the January occurrence"
[[ "$(field .task.due_date)" == "2099-02-28" && "$(field .advanced)" == "true" ]] || fail "first completion: $BODY"
ok "next occurrence: 2099-02-28"

req POST "/api/tasks/$M/complete" "$A" '{}'
expect 200 "a completes the February occurrence"
[[ "$(field .task.due_date)" == "2099-03-31" ]] || fail "second completion: $BODY"
ok "next occurrence: 2099-03-31"

req POST "/api/tasks/$M/complete" "$B" '{"occurrence_date":"2099-02-28"}'
expect 200 "completing February again (other device)"
[[ "$(field .duplicate)" == "true" && "$(field .task.due_date)" == "2099-03-31" ]] || fail "idempotence: $BODY"
ok "duplicate completion changes nothing"

req GET "/api/collections/completions/records?filter=(task_id='$M')&sort=occurrence_date" "$A"
[[ "$(field '[.items[].occurrence_date] | join(",")')" == "2099-01-31,2099-02-28" ]] || fail "completions: $BODY"
ok "two completions recorded"

# --- Natural language (/api/parse, fake provider only) ----------------------------

req POST /api/parse "" '{"text":"x"}'
expect 401 "/api/parse requires authentication"

req POST /api/parse "$A" '{"text":"appeler le plombier demain 9h urgent","now":"2026-12-19T10:00:00","timezone":"Europe/Paris"}'
expect 200 "a parses a sentence"
[[ "$(field .provider)" == "fake" ]] || fail "LLM provider is '$(field .provider)', not fake: tests must never call a real LLM"
ok "provider is fake"
[[ "$(field '.draft | "\(.title)|\(.due_date)|\(.due_time)|\(.priority)"')" == "Appeler le plombier|2026-12-20|09:00|1" ]] \
  || fail "parse draft: $BODY"
[[ "$(field .draft.project_id)" != "" ]] || fail "parse draft has no project"
ok "draft: title, date, time, priority, project"

req POST /api/parse "$A" '{"text":"__fail__ acheter du pain"}'
expect 200 "provider failure is not an HTTP error"
[[ "$(field .status)" == "to_parse" ]] || fail "fallback: $BODY"
ok "provider failure -> to_parse"

echo "smoke: all checks passed"
