#!/usr/bin/env bash
# Runs the pen tests and copies out the screenshots of our own test page.
mkdir -p results
# The emulator's home screen sometimes freezes, and its "not responding" window then swallows the pen.
adb shell settings put global hide_error_dialogs 1
adb shell rm -f /sdcard/Download/*.png
ADB=$(type -P adb)
# adb itself can hang when the emulator does, so nothing may wait forever.
adb() { timeout "${LIMIT:-30}" "$ADB" "$@"; }
sleep 20      # let the first start settle
LIMIT=120 adb install -r app/build/outputs/apk/debug/app-debug.apk
LIMIT=120 adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
run() {
  adb shell am force-stop com.google.android.apps.nexuslauncher
  adb logcat -c
  echo "== $1 ${2:-tablet} $(date +%T)"
  LIMIT=200 adb shell am instrument -w -e class "io.github.amoghsutar.elio.PenTest#$1" -e tag "${2:-tablet}" \
    io.github.amoghsutar.elio.test/androidx.test.runner.AndroidJUnitRunner | tee "results/$1-${2:-tablet}.txt"
  adb logcat -d -b main,system,crash -s libc:F DEBUG:F ELIO:I TestRunner:I ActivityTaskManager:W AndroidRuntime:E chromium:E | tail -90 | tee "results/$1-${2:-tablet}.log"
  if ! grep -q '^OK (' "results/$1-${2:-tablet}.txt"; then
    adb exec-out screencap -p > "results/failed-$1-${2:-tablet}.png"
    adb shell am force-stop io.github.amoghsutar.elio
  fi
  grep -q '^OK (' "results/$1-${2:-tablet}.txt"
}
own=0
for i in $(seq 1 14); do run exportsWithNotes try$i || own=1; done
exit $own
