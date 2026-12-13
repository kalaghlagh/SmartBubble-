#!/usr/bin/env bash
# Runs every instrumented test (app/src/androidTest: section editor, app-wide smoke tests in
# EN/FR/AR, class initialization on ART, PDF engine) on the running emulator and keeps the
# evidence in device-test-output/: am instrument output, full logcat, every FATAL EXCEPTION with
# its stack trace, and the screenshots the test wrote. Exits non-zero when a test failed or the
# app process crashed.
set -u
# OUT: evidence folder; TEST_CLASSES: comma-separated test classes to run (default: all).
out=${OUT:-device-test-output}
pkg=com.aistudio.smartbubble.prod
mkdir -p "$out"
apk=$(ls app/build/outputs/apk/debug/*.apk | head -1)
test_apk=$(ls app/build/outputs/apk/androidTest/debug/*.apk | head -1)
adb shell getprop ro.build.version.release > "$out/android-version.txt"
adb shell getprop ro.build.version.sdk >> "$out/android-version.txt"
# Run #42 evidence: during the editor tests the focused window was
# "Application Not Responding: com.google.android.apps.nexuslauncher" (the emulator's launcher
# stopped responding; its ANR dialog covered the app under test, and even a real tap landed on
# it). System error dialogs are hidden on this emulator, as device labs do, so another app's
# hang cannot cover the app under test. An ANR of the app itself still fails the run (below).
adb shell settings put global hide_error_dialogs 1
echo "hide_error_dialogs=$(adb shell settings get global hide_error_dialogs | tr -d '\r')" >> "$out/android-version.txt"
adb install -r -g "$apk"
adb install -r -g "$test_apk"
# Large buffers in every log (main, system, events, crash): the whole run must stay in logcat
# so focus changes can be matched to the test that was running.
adb logcat -b all -G 16M || adb logcat -G 16M || true
adb logcat -b all -c
adb shell dumpsys window displays | grep -E "mCurrentFocus" | sed 's/^/before tests: /' > "$out/window-focus-start.txt" || true
adb shell am instrument -w -r ${TEST_CLASSES:+-e class "$TEST_CLASSES"} "$pkg.test/androidx.test.runner.AndroidJUnitRunner" | tee "$out/instrument.txt"
adb logcat -b all -d -v threadtime > "$out/logcat.txt"
adb shell dumpsys window displays | grep -E "mCurrentFocus|mFocusedApp" > "$out/window-focus.txt" || true
for d in thesis-device app-device; do
  adb pull "/sdcard/Android/data/$pkg/files/$d" "$out/screenshots-$d" || echo "no $d screenshots pulled"
done
grep -n -A80 "FATAL EXCEPTION" "$out/logcat.txt" > "$out/fatal-exceptions.txt" || true
grep -n "AndroidRuntime\|System.err" "$out/logcat.txt" | head -400 > "$out/androidruntime.txt" || true
# Clipboard access decisions of Android (e.g. "Denying clipboard access ... not in focus") and the
# app's own editor / file messages, to explain a paste or open failure without the full logcat.
grep -n -i "clipboard\|ThesisEditor\|DeliveryManager\|AppSmokeDeviceTest\|ANR in\|not responding\|TestRunner: failed" "$out/logcat.txt" | grep -v "ClipboardDataHandler\|SystemServerTiming" | head -300 > "$out/app-events.txt" || true
# Focus timeline: test start/end, every input focus change (events: input_focus, focus requests),
# activity resume/pause of this app, the clipboard preview, ANRs and system dialogs, in time order.
grep -E "TestRunner: (started|finished|failed)|input_focus|InputDispatcher.*[Ff]ocus|WindowManager.*[Ff]ocus|wm_(on_resume|on_paused|on_stop|on_destroy|set_resumed|focused)|am_(anr|crash|proc_died)|ANR in|not responding|ClipboardOverlay|[Cc]lipboard[Oo]verlay|ClipboardListener|Denying clipboard|ThesisEditorDeviceTest" "$out/logcat.txt" > "$out/focus-timeline.txt" || true
# Every ANR during the run, of any app, with its time.
grep -E "am_anr|ANR in " "$out/logcat.txt" > "$out/anrs.txt" || true
if grep -q "com.aistudio.smartbubble.prod" "$out/anrs.txt"; then
  echo "::error::The app itself was not responding (ANR) during the device tests:"; cat "$out/anrs.txt"
  app_anr=1
fi
if [ -s "$out/fatal-exceptions.txt" ]; then echo "::error::The app crashed during the device tests (see fatal-exceptions.txt)."; cat "$out/fatal-exceptions.txt"; fi
if grep -q "FAILURES!!!\|INSTRUMENTATION_FAILED\|Process crashed" "$out/instrument.txt" || ! grep -q "^OK (" "$out/instrument.txt"; then
  echo "::error::Device tests failed."
  exit 1
fi
[ -s "$out/fatal-exceptions.txt" ] && exit 1
[ -n "${app_anr:-}" ] && exit 1
# A separate force-stopped launch after the tests leaves the test fixtures unchanged.
# Report Android's TotalTime and LaunchState, without inferring physical device performance.
adb shell am start -W -S -n "$pkg/com.example.MainActivity" | tee "$out/launch.txt"
grep -q "Status: ok" "$out/launch.txt" || exit 1
exit 0
