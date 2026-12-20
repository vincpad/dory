#!/usr/bin/env bash
# Starts the test emulator (AVD "todo_api"), headless or with a window
# (WINDOW=1), and waits for the boot.
# Uses the Google APIs image of the latest stable API installed: arm64-v8a on
# Apple Silicon, x86_64 elsewhere.
set -euo pipefail

if [[ -z "${ANDROID_HOME:-}" ]]; then
  [[ -d /opt/homebrew/share/android-commandlinetools ]] && export ANDROID_HOME=/opt/homebrew/share/android-commandlinetools
fi
[[ -n "${ANDROID_HOME:-}" && -d "$ANDROID_HOME" ]] || { echo "ANDROID_HOME n'est pas défini (SDK Android requis)" >&2; exit 2; }
export PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH"
if [[ -z "${JAVA_HOME:-}" && -x /usr/libexec/java_home ]]; then export JAVA_HOME=$(/usr/libexec/java_home -v 21); fi

AVD=todo_api
case "$(uname -m)" in
  arm64|aarch64) ABI=arm64-v8a ;;
  *) ABI=x86_64 ;;
esac

if ! emulator -list-avds | grep -qx "$AVD"; then
  # Latest stable (non-preview) Google APIs image installed for this ABI.
  IMAGE=$(ls -d "$ANDROID_HOME"/system-images/android-*/google_apis/"$ABI" 2>/dev/null \
    | sed -E 's#.*/system-images/(android-[0-9.]+)/.*#\1#' | grep -E '^android-[0-9]+(\.[0-9]+)?$' | sort -V | tail -1)
  [[ -n "$IMAGE" ]] || { echo "Aucune image system-images;android-*;google_apis;$ABI installée (sdkmanager)" >&2; exit 2; }
  echo "Création de l'AVD $AVD ($IMAGE, $ABI)"
  echo no | avdmanager create avd -n "$AVD" -k "system-images;$IMAGE;google_apis;$ABI" -d pixel_7 >/dev/null
fi

if adb devices | grep -q '^emulator-'; then
  echo "Un émulateur tourne déjà"
else
  if [[ "${WINDOW:-0}" == 1 ]]; then
    # With a window, to try the app by hand (make emulator-gui).
    emulator -avd "$AVD" -no-audio -no-boot-anim >/tmp/emulator-$AVD.log 2>&1 &
  else
    emulator -avd "$AVD" -no-window -no-audio -no-snapshot -no-boot-anim -gpu swiftshader_indirect >/tmp/emulator-$AVD.log 2>&1 &
  fi
  echo "Émulateur lancé (logs : /tmp/emulator-$AVD.log)"
fi

adb wait-for-device
for _ in $(seq 1 180); do
  [[ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" == "1" ]] && break
  sleep 2
done
[[ "$(adb shell getprop sys.boot_completed | tr -d '\r')" == "1" ]] || { echo "Le démarrage n'a pas abouti" >&2; exit 1; }
# Faster, steadier UI tests.
adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
adb shell settings put global animator_duration_scale 0
echo "Émulateur prêt : $(adb shell getprop ro.build.version.release | tr -d '\r') (API $(adb shell getprop ro.build.version.sdk | tr -d '\r'))"
