#!/usr/bin/env bash
# Runs the pen tests and copies out the screenshots of our own test page.
mkdir -p results
# The emulator's home screen sometimes freezes, and its "not responding" window then swallows the pen.
adb shell settings put global hide_error_dialogs 1
# On a busy machine a quick tap can take half a second. That must not count as a long press.
adb shell settings put secure long_press_timeout 2500
adb shell rm -f /sdcard/Download/*.png
ADB=$(type -P adb)
# adb itself can hang when the emulator does, so nothing may wait forever.
adb() { timeout "${LIMIT:-30}" "$ADB" "$@"; }
sleep 60      # let the first start settle
LIMIT=120 adb install -r app/build/outputs/apk/debug/app-debug.apk
LIMIT=120 adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
# Now and then the emulator's own drawing code (libhwui) falls over while a finished test closes the app.
# Such a run says nothing, so it is repeated. Any other failure counts.
run() {
  for try in 1 2 3; do
    once "$@" && return 0
    grep -q 'libhwui.so.*DrawFrameTask' "results/$1-${2:-tablet}.log" || return 1
    echo "::notice::The emulator crashed while closing $1. Trying again."
  done
  return 1
}
once() {
  adb shell am force-stop com.google.android.apps.nexuslauncher
  adb logcat -c
  echo "== $1 ${2:-tablet} $(date +%T)"
  LIMIT=300 adb shell am instrument -w -e class "io.github.amoghsutar.elio.PenTest#$1" -e tag "${2:-tablet}" \
    io.github.amoghsutar.elio.test/androidx.test.runner.AndroidJUnitRunner | tee "results/$1-${2:-tablet}.txt"
  adb logcat -d -b main,system,crash -s libc:F DEBUG:F ELIO:I TestRunner:I ActivityTaskManager:W AndroidRuntime:E chromium:E | tail -90 | tee "results/$1-${2:-tablet}.log"
  if ! grep -q '^OK (' "results/$1-${2:-tablet}.txt"; then
    adb exec-out screencap -p > "results/failed-$1-${2:-tablet}.png"
    adb shell am force-stop io.github.amoghsutar.elio
  fi
  grep -q '^OK (' "results/$1-${2:-tablet}.txt"
}
run inkStaysWithItsParagraph; own=$?
run loopHasNoSpikes || own=1
run highlighterTextAndComments || own=1
run savedPageWorksWithoutTheSite || own=1
run thicknessButtonsLookDifferent || own=1
run pdfIsReadWrittenOnAndRemembered || own=1
run notesTravelBetweenDevices || own=1
run bookNotesStayOnTheirWords || own=1
run lassoMovesAndDeletes || own=1
run exportsWithNotes || own=1
run toolbarFloatsAndThePenNeverTypes || own=1
run screens || own=1
# The same at the size of a large phone.
adb shell wm size 1080x2340; adb shell wm density 420; sleep 4
run screens phone || own=1
adb shell wm size reset; adb shell wm density reset; sleep 4
# The update button, for real: ELIO fetches a build that calls itself 9.9.9 and installs it over itself.
adb push next.apk /data/local/tmp/elio-next.apk
adb shell appops set io.github.amoghsutar.elio REQUEST_INSTALL_PACKAGES allow
run updatesItself > /dev/null
for i in $(seq 1 20); do
  NOW=$(adb shell dumpsys package io.github.amoghsutar.elio | grep -m1 versionName | tr -d '\r ')
  [ "$NOW" = "versionName=9.9.9" ] && break
  sleep 2
done
echo "after the update: $NOW"
[ "$NOW" = "versionName=9.9.9" ] || { cat results/updatesItself-tablet.*; own=1; }
# Last, because this heavy site sometimes brings the whole emulator down. It only gives warnings.
LIMIT=90 adb pull /sdcard/Download/. results/ > /dev/null || true
run realPageOffline || echo "::warning::The offline check of the live website did not pass"
adb shell cmd connectivity airplane-mode disable; sleep 5
run realPage || echo "::warning::The check on the live website did not pass"
LIMIT=90 adb pull /sdcard/Download/. results/ > /dev/null || true
exit $own
