#!/usr/bin/env bash
# Installs the release APK in the running emulator and checks that the app
# starts without a crash. A start crash like in 0.9.100 stops the job.
set -euo pipefail

APK="${1:?Pfad zur Release-APK fehlt}"
PACKAGE="de.nova.player"
ACTIVITY="$PACKAGE/.MainActivity"
WAIT_SECONDS=10

if [ ! -f "$APK" ]; then
  echo "::error::APK nicht gefunden: $APK"
  exit 1
fi

ADB="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}/platform-tools/adb"
if [ ! -x "$ADB" ]; then
  ADB="$(command -v adb || true)"
fi
if [ -z "$ADB" ]; then
  echo "::error::adb wurde nicht gefunden."
  exit 1
fi

echo "Installiere $APK"
"$ADB" install -r "$APK"

# Start from a clean state: no old process and no old log lines.
"$ADB" shell wm dismiss-keyguard || true
"$ADB" shell am force-stop "$PACKAGE" || true
"$ADB" logcat -b all -c || true

echo "Starte $PACKAGE"
"$ADB" shell am start -W -n "$ACTIVITY"

# Wait for the process, then give the first screen time to build.
PID=""
for _ in $(seq 1 20); do
  PID="$("$ADB" shell pidof "$PACKAGE" 2>/dev/null | tr -d '\r' || true)"
  if [ -n "$PID" ]; then break; fi
  sleep 1
done

if [ -z "$PID" ]; then
  echo "::error::Nova startet nicht: Nach dem Start läuft kein Prozess."
  "$ADB" logcat -d -b crash | tail -80 || true
  "$ADB" logcat -d -t 80 | tail -80 || true
  exit 1
fi

sleep "$WAIT_SECONDS"

CRASH="$("$ADB" logcat -d -b crash 2>/dev/null | grep -F "$PACKAGE" || true)"
ALIVE="$("$ADB" shell pidof "$PACKAGE" 2>/dev/null | tr -d '\r' || true)"

if [ -n "$CRASH" ]; then
  echo "::error::Nova ist beim Start abgestürzt."
  printf '%s\n' "$CRASH"
  echo "--- letzte Zeilen ---"
  "$ADB" logcat -d -t 120 | grep -E "$PACKAGE|AndroidRuntime|FATAL" || true
  exit 1
fi

if [ -z "$ALIVE" ]; then
  echo "::error::Nova läuft nach dem Start nicht mehr."
  "$ADB" logcat -d -t 120 | grep -E "$PACKAGE|AndroidRuntime|FATAL" || true
  exit 1
fi

if ! "$ADB" shell dumpsys activity activities 2>/dev/null | grep -qF "$ACTIVITY"; then
  echo "::error::Nova startet, aber die MainActivity ist nicht aktiv."
  "$ADB" shell dumpsys activity activities | grep -E "ResumedActivity|topResumedActivity|mFocusedApp" || true
  exit 1
fi

echo "Starttest bestanden: Nova läuft nach ${WAIT_SECONDS} s, kein Absturz im Protokoll (PID $ALIVE)."
