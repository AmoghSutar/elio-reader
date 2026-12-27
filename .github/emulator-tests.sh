#!/usr/bin/env bash
# Runs the pen tests and copies out the screenshots of our own test page.
mkdir -p results
# The emulator's home screen sometimes freezes, and its "not responding" window then swallows the pen.
adb shell settings put global hide_error_dialogs 1
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
run() {
  adb logcat -c
  adb shell am instrument -w -e class "io.github.amoghsutar.elio.PenTest#$1" \
    io.github.amoghsutar.elio.test/androidx.test.runner.AndroidJUnitRunner | tee "results/$1.txt"
  adb logcat -d -s ELIO:I AndroidRuntime:E chromium:E | tail -60 | tee "results/$1.log"
  grep -q '^OK (' "results/$1.txt"
}
run inkStaysWithItsParagraph; own=$?
run loopHasNoSpikes || own=1
run highlighterTextAndComments || own=1
run savedPageWorksWithoutTheSite || own=1
run thicknessButtonsLookDifferent || own=1
run realPageOffline || echo "::warning::The offline check of the live website did not pass"
adb shell cmd connectivity airplane-mode disable; sleep 5
run realPage || echo "::warning::The check on the live website did not pass"
for i in 1-written 2-section-opened 3-scrolled 4-reopened 5-turned 6-loop 7-notes 8-library 9-offline; do
  adb pull "/sdcard/Download/$i.png" results/ || true
done
exit $own
