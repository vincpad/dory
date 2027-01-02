#!/usr/bin/env bash
# Instrumented end-to-end test on the emulator against the dev stack.
# Needs: make dev, scripts/emulator.sh (or a running emulator), the Android SDK.
set -euo pipefail
cd "$(dirname "$0")/.."

if [[ -z "${ANDROID_HOME:-}" && -d /opt/homebrew/share/android-commandlinetools ]]; then
  export ANDROID_HOME=/opt/homebrew/share/android-commandlinetools
fi
[[ -n "${ANDROID_HOME:-}" ]] || { echo "SDK Android introuvable (ANDROID_HOME)" >&2; exit 2; }
if [[ -z "${JAVA_HOME:-}" && -x /usr/libexec/java_home ]]; then export JAVA_HOME=$(/usr/libexec/java_home -v 21); fi
export PATH="$ANDROID_HOME/platform-tools:$PATH"

PB_URL=http://127.0.0.1:8090
PKG=io.github.vincpad.farouk
COMPOSE=(docker compose -f compose.yml -f compose.dev.yml)
PB_EXEC=("${COMPOSE[@]}" exec -T pocketbase /pb/todo-server --dir=/pb/pb_data)

curl -fsS "$PB_URL/api/health" >/dev/null || { echo "Stack not running: make dev" >&2; exit 1; }
adb get-state >/dev/null 2>&1 || { echo "Aucun émulateur : scripts/emulator.sh" >&2; exit 1; }

RUN=$(date +%s)$RANDOM
SU_EMAIL="it-$RUN@example.test"
SU_PASS="it-$(od -An -N12 -tx1 /dev/urandom | tr -d ' \n')"
USER_EMAIL="android-$RUN@example.test"
USER_PASS="pw-$(od -An -N8 -tx1 /dev/urandom | tr -d ' \n')"
SU_TOKEN="" USER_ID=""

cleanup() {
  set +e
  adb shell svc wifi enable >/dev/null 2>&1
  adb shell svc data enable >/dev/null 2>&1
  [[ -n "$USER_ID" ]] && curl -s -o /dev/null -X DELETE -H "Authorization: $SU_TOKEN" "$PB_URL/api/collections/users/records/$USER_ID"
  "${PB_EXEC[@]}" superuser delete "$SU_EMAIL" >/dev/null 2>&1
}
trap cleanup EXIT

"${PB_EXEC[@]}" superuser upsert "$SU_EMAIL" "$SU_PASS" >/dev/null
SU_TOKEN=$(curl -fsS -X POST -H 'Content-Type: application/json' \
  -d "{\"identity\":\"$SU_EMAIL\",\"password\":\"$SU_PASS\"}" "$PB_URL/api/collections/_superusers/auth-with-password" | jq -r .token)
USER_ID=$(curl -fsS -X POST -H 'Content-Type: application/json' -H "Authorization: $SU_TOKEN" \
  -d "{\"email\":\"$USER_EMAIL\",\"password\":\"$USER_PASS\",\"passwordConfirm\":\"$USER_PASS\",\"name\":\"Android IT\"}" \
  "$PB_URL/api/collections/users/records" | jq -r .id)

(cd android && ./gradlew --no-daemon -q :app:installDebug :app:installDebugAndroidTest)
adb shell pm clear "$PKG" >/dev/null
adb shell pm grant "$PKG" android.permission.ACCESS_LOCAL_NETWORK

OUT=$(adb shell am instrument -w -r \
  -e email "$USER_EMAIL" -e password "$USER_PASS" -e server http://10.0.2.2:8090 \
  "$PKG.test/androidx.test.runner.AndroidJUnitRunner")
echo "$OUT" | grep -E "INSTRUMENTATION_STATUS: (class|test)=|INSTRUMENTATION_STATUS_CODE|Tests run|OK \(|FAILURES|Error|Exception" | sed 's/INSTRUMENTATION_STATUS: //' | uniq
echo "$OUT" | grep -q "^OK (" || { echo "android-it: FAILED" >&2; echo "$OUT" | grep -A15 "stack=" | head -40 >&2; exit 1; }
echo "android-it: all tests passed"
