#!/usr/bin/env bash
# Copies one account's projects and tasks from an instance (default: the
# local dev stack) to another (default: production), with their reminders and
# labels. Dry run unless --apply.
#
#   scripts/transfer.sh --to-url https://farouk.example.com [--to EMAIL] [--apply] [--with-done] [--from EMAIL]
#
# The destination password is asked for (or read from TO_PASSWORD); the
# source defaults to the dev seed account (SRC_URL overrides the local stack).
#
# Records keep their ids on the destination, so a second run skips what was
# already copied. Projects are matched by name (inboxes by space name);
# assignees, sharing and completion history are not copied.
set -euo pipefail

SRC_URL="${SRC_URL:-http://127.0.0.1:8090}"
DST_URL="${DST_URL:-}"
FROM="alice@example.com"
FROM_PASSWORD="${FROM_PASSWORD:-password123}" # dev seed account
TO=""
APPLY=0
WITH_DONE=0

while [[ $# -gt 0 ]]; do
  case "$1" in
    --apply) APPLY=1 ;;
    --with-done) WITH_DONE=1 ;;
    --from) FROM="$2"; shift ;;
    --to) TO="$2"; shift ;;
    --to-url) DST_URL="$2"; shift ;;
    *) echo "usage: $0 --to-url URL [--to EMAIL] [--apply] [--with-done] [--from EMAIL]" >&2; exit 2 ;;
  esac
  shift
done

command -v jq >/dev/null || { echo "jq is required" >&2; exit 1; }
[[ -n "$DST_URL" ]] || read -rp "Adresse de l'instance de destination (https://…) : " DST_URL </dev/tty
DST_URL="${DST_URL%/}"
[[ -n "$TO" ]] || read -rp "Compte de destination sur $DST_URL (e-mail) : " TO </dev/tty
if [[ -z "${TO_PASSWORD:-}" ]]; then
  read -rsp "Mot de passe de $TO : " TO_PASSWORD </dev/tty
  echo
fi

# --- HTTP helpers -------------------------------------------------------------

STATUS="" BODY=""
BODY_FILE=$(mktemp)
trap 'rm -f "$BODY_FILE"' EXIT

# api BASE TOKEN METHOD PATH [JSON] -> STATUS, BODY
api() {
  local args=(-sS -m 30 -X "$3" -o "$BODY_FILE" -w '%{http_code}' -H "Content-Type: application/json")
  [[ -n "$2" ]] && args+=(-H "Authorization: $2")
  [[ -n "${5:-}" ]] && args+=(--data "$5")
  STATUS=$(curl "${args[@]}" "$1$4")
  BODY=$(cat "$BODY_FILE")
}

login() { # login BASE EMAIL PASSWORD -> prints the token
  local body
  body=$(jq -nc --arg i "$2" --arg p "$3" '{identity: $i, password: $p}')
  api "$1" "" POST /api/collections/users/auth-with-password "$body"
  [[ "$STATUS" == 200 ]] || { echo "connexion refusée sur $1 pour $2 (HTTP $STATUS)" >&2; exit 1; }
  jq -r .token <<<"$BODY"
}

# list BASE TOKEN COLLECTION FILTER -> JSON array of every record
list() {
  local page=1 out='[]' items
  while :; do
    api "$1" "$2" GET "/api/collections/$3/records?perPage=500&page=$page&filter=$(jq -rn --arg f "$4" '$f|@uri')"
    [[ "$STATUS" == 200 ]] || { echo "lecture de $3 sur $1 : HTTP $STATUS $BODY" >&2; exit 1; }
    items=$(jq -c .items <<<"$BODY")
    out=$(jq -c --argjson a "$out" --argjson b "$items" -n '$a + $b')
    [[ $(jq length <<<"$items") -lt 500 ]] && break
    page=$((page + 1))
  done
  echo "$out"
}

exists() { # exists BASE TOKEN COLLECTION ID
  api "$1" "$2" GET "/api/collections/$3/records/$4"
  [[ "$STATUS" == 200 ]]
}

created=0 skipped=0
create() { # create COLLECTION JSON LABEL
  local id
  id=$(jq -r .id <<<"$2")
  if exists "$DST_URL" "$DST" "$1" "$id"; then
    echo "  déjà là    $3"
    skipped=$((skipped + 1))
    return
  fi
  if [[ $APPLY == 0 ]]; then
    echo "  à créer    $3"
    created=$((created + 1))
    return
  fi
  api "$DST_URL" "$DST" POST "/api/collections/$1/records" "$2"
  [[ "$STATUS" == 200 ]] || { echo "ÉCHEC $1 « $3 » : HTTP $STATUS $BODY" >&2; exit 1; }
  echo "  créé       $3"
  created=$((created + 1))
}

# --- Accounts -----------------------------------------------------------------

SRC=$(login "$SRC_URL" "$FROM" "$FROM_PASSWORD")
DST=$(login "$DST_URL" "$TO" "$TO_PASSWORD")
unset TO_PASSWORD
api "$SRC_URL" "$SRC" POST /api/collections/users/auth-refresh
SRC_ME=$(jq -r .record.id <<<"$BODY")
api "$DST_URL" "$DST" POST /api/collections/users/auth-refresh
DST_ME=$(jq -r .record.id <<<"$BODY")

echo "Source      : $SRC_URL ($FROM)"
echo "Destination : $DST_URL ($TO)"
[[ $APPLY == 1 ]] && echo "Mode        : ÉCRITURE" || echo "Mode        : simulation (ajouter --apply pour écrire)"
echo

# --- Spaces and projects --------------------------------------------------------

src_spaces=$(list "$SRC_URL" "$SRC" spaces "user_id = \"$SRC_ME\" && deleted_at = \"\"")
dst_spaces=$(list "$DST_URL" "$DST" spaces "user_id = \"$DST_ME\" && deleted_at = \"\"")
src_members=$(list "$SRC_URL" "$SRC" project_members "user_id = \"$SRC_ME\" && deleted_at = \"\"")
dst_members=$(list "$DST_URL" "$DST" project_members "user_id = \"$DST_ME\" && deleted_at = \"\"")
src_projects=$(list "$SRC_URL" "$SRC" projects 'deleted_at = ""')
dst_projects=$(list "$DST_URL" "$DST" projects 'deleted_at = ""')

statuses='status != "done"'
[[ $WITH_DONE == 1 ]] && statuses='status != ""'
src_tasks=$(list "$SRC_URL" "$SRC" tasks "deleted_at = \"\" && $statuses")

# Source project id -> destination project id (JSON: bash 3.2 has no maps).
PROJECT='{}'
echo "Projets"
while IFS=$'\t' read -r pid space_id; do
  p=$(jq -c --arg id "$pid" '.[] | select(.id == $id)' <<<"$src_projects")
  [[ -n "$p" ]] || continue # deleted project
  name=$(jq -r .name <<<"$p")
  space_name=$(jq -r --arg id "$space_id" '.[] | select(.id == $id) | .name' <<<"$src_spaces")
  dst_space=$(jq -r --arg n "$space_name" '[.[] | select(.name == $n)][0].id // empty' <<<"$dst_spaces")
  [[ -n "$dst_space" ]] || dst_space=$(jq -r '.[0].id' <<<"$dst_spaces")
  if [[ $(jq -r .is_inbox <<<"$p") == true ]]; then
    target=$(jq -r --arg s "$dst_space" --argjson projects "$dst_projects" \
      '[.[] | select(.space_id == $s) | .project_id as $pid | $projects[] | select(.id == $pid and .is_inbox)][0].id // empty' <<<"$dst_members")
    echo "  boîte      $space_name"
  elif ! jq -e --arg id "$pid" 'any(.[]; .project_id == $id)' <<<"$src_tasks" >/dev/null; then
    echo "  ignoré     $name (aucune tâche à copier)"
    continue
  else
    # Same name already on the destination (any of my spaces): reuse it.
    target=$(jq -r --arg n "$name" --argjson members "$dst_members" \
      '[.[] | select(.name == $n and (.is_inbox | not)) | .id as $id | select([$members[] | .project_id] | index($id))][0].id // empty' <<<"$dst_projects")
    if [[ -n "$target" ]]; then
      echo "  existant   $name ($space_name)"
    else
      target="$pid"
      create projects "$(jq -c --arg owner "$DST_ME" --arg space "$dst_space" \
        '{id, owner_id: $owner, name, color, position, archived, space_id: $space}' <<<"$p")" "$name ($space_name)"
    fi
  fi
  PROJECT=$(jq -c --arg k "$pid" --arg v "$target" '. + {($k): $v}' <<<"$PROJECT")
done < <(jq -r '.[] | [.project_id, .space_id] | @tsv' <<<"$src_members")

# --- Tasks ----------------------------------------------------------------------

echo
echo "Tâches"
# Parents first, so a subtask's parent_id exists on the destination.
while IFS= read -r t; do
  pid=$(jq -r .project_id <<<"$t")
  dst_pid=$(jq -r --arg k "$pid" '.[$k] // empty' <<<"$PROJECT")
  [[ -n "$dst_pid" ]] || continue
  parent=$(jq -r .parent_id <<<"$t")
  if [[ -n "$parent" ]] && ! jq -e --arg id "$parent" 'any(.[]; .id == $id)' <<<"$src_tasks" >/dev/null; then
    continue # parent not copied (done or deleted)
  fi
  create tasks "$(jq -c --arg p "$dst_pid" \
    '{id, project_id: $p, parent_id, title, description, priority, due_date, due_time, timezone, rrule,
      recurrence_mode, status, raw_input, position, completed_at, catch_up}' <<<"$t")" \
    "$(jq -r '.title + (if .due_date != "" then "  (" + .due_date + (if .due_time != "" then " " + .due_time else "" end) + ")" else "" end)' <<<"$t")"
done < <(jq -c 'sort_by(.parent_id != "") | .[]' <<<"$src_tasks")
copied_ids=$(jq -c --argjson projects "$PROJECT" \
  '[.[] | select($projects[.project_id]) | .id]' <<<"$src_tasks")

# --- Reminders and labels --------------------------------------------------------

echo
echo "Rappels et labels"
reminders=$(list "$SRC_URL" "$SRC" reminders "user_id = \"$SRC_ME\" && deleted_at = \"\"")
while IFS= read -r r; do
  create reminders "$(jq -c --arg u "$DST_ME" '{id, task_id, user_id: $u, type, offset_minutes, remind_at}' <<<"$r")" \
    "rappel $(jq -r '.offset_minutes' <<<"$r") min → $(jq -r --arg id "$(jq -r .task_id <<<"$r")" '.[] | select(.id == $id) | .title' <<<"$src_tasks")"
done < <(jq -c --argjson ids "$copied_ids" '.[] | select(.task_id as $t | $ids | index($t))' <<<"$reminders")

src_labels=$(list "$SRC_URL" "$SRC" labels "user_id = \"$SRC_ME\" && deleted_at = \"\"")
dst_labels=$(list "$DST_URL" "$DST" labels "user_id = \"$DST_ME\" && deleted_at = \"\"")
links=$(list "$SRC_URL" "$SRC" task_labels "user_id = \"$SRC_ME\" && deleted_at = \"\"")
LABEL='{}'
while IFS= read -r link; do
  lid=$(jq -r .label_id <<<"$link")
  dst_lid=$(jq -r --arg k "$lid" '.[$k] // empty' <<<"$LABEL")
  if [[ -z "$dst_lid" ]]; then
    l=$(jq -c --arg id "$lid" '.[] | select(.id == $id)' <<<"$src_labels")
    [[ -n "$l" ]] || continue
    existing=$(jq -r --arg n "$(jq -r .name <<<"$l")" '[.[] | select(.name == $n)][0].id // empty' <<<"$dst_labels")
    if [[ -n "$existing" ]]; then
      dst_lid="$existing"
    else
      dst_lid="$lid"
      create labels "$(jq -c --arg u "$DST_ME" '{id, user_id: $u, name, color}' <<<"$l")" "label #$(jq -r .name <<<"$l")"
    fi
  fi
  LABEL=$(jq -c --arg k "$lid" --arg v "$dst_lid" '. + {($k): $v}' <<<"$LABEL")
  create task_labels "$(jq -c --arg u "$DST_ME" --arg l "$dst_lid" '{id, task_id, label_id: $l, user_id: $u}' <<<"$link")" \
    "label sur $(jq -r --arg id "$(jq -r .task_id <<<"$link")" '.[] | select(.id == $id) | .title' <<<"$src_tasks")"
done < <(jq -c --argjson ids "$copied_ids" '.[] | select(.task_id as $t | $ids | index($t))' <<<"$links")

echo
if [[ $APPLY == 1 ]]; then
  echo "Terminé : $created créé(s), $skipped déjà présent(s)."
else
  echo "Simulation : $created à créer, $skipped déjà présent(s). Relancer avec --apply pour écrire."
fi
