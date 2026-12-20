#!/usr/bin/env bash
set -euo pipefail
pkg=com.ling20.translator
previous="$RUNNER_TEMP/previous.apk"
adb root
adb wait-for-device
data="/data/user/0/$pkg"
if [[ -s "$previous" ]]; then
    adb install "$previous"
    adb shell "mkdir -p '$data/files/models' '$data/shared_prefs'"
    adb shell "echo 'model file retention check' > '$data/files/models/update-fixture'"
    adb shell "cat > '$data/shared_prefs/ling_preferences.xml'" <<'XML'
<?xml version="1.0" encoding="utf-8"?><map><string name="translation_history">[{"id":123,"source":"ENGLISH","target":"RUSSIAN","input":"water","output":"вода","createdAtMillis":1}]</string></map>
XML
    adb shell "cat > '$data/shared_prefs/ling_model_preferences.xml'" <<'XML'
<?xml version="1.0" encoding="utf-8"?><map><string name="model_name">test-model.gguf</string></map>
XML
    adb shell "chown -R \$(stat -c %u:%g '$data') '$data/files' '$data/shared_prefs'"
    check_data() { adb shell "cd '$data' && sha256sum files/models/update-fixture shared_prefs/ling_preferences.xml shared_prefs/ling_model_preferences.xml"; }
    check_data > "$RUNNER_TEMP/data-before"
fi
adb install -r app/build/outputs/apk/optimized/app-optimized.apk
if [[ -s "$previous" ]]; then
    check_data > "$RUNNER_TEMP/data-after"
    diff -u "$RUNNER_TEMP/data-before" "$RUNNER_TEMP/data-after"
fi
adb shell am start -W -n "$pkg/.MainActivity" | tee "$RUNNER_TEMP/start.log"
grep -q 'Status: ok' "$RUNNER_TEMP/start.log"
adb install -r app/build/outputs/apk/androidTest/optimized/*-androidTest.apk
# Scoped storage does not let the shell create another app's Android/data directory.
fixtures="$data/files/device-tests"
adb shell "mkdir -p '$fixtures'"
if [[ ! -s "$RUNNER_TEMP/Ling-camera-from-RU.zip" ]]; then
    python3 tools/pack_camera_models.py from-RU "$RUNNER_TEMP/Ling-camera-from-RU.zip"
fi
python3 - "$RUNNER_TEMP" <<'PYTHON'
import sys, wave, zipfile
from pathlib import Path
root = Path(sys.argv[1])
with wave.open('third_party/whisper.cpp/samples/jfk.wav') as f:
    assert (f.getframerate(), f.getsampwidth(), f.getnchannels()) == (16000, 2, 1)
    (root / 'dialog.pcm').write_bytes(f.readframes(f.getnframes()))
with zipfile.ZipFile(root / 'Ling-dialog.zip', 'w', compression=zipfile.ZIP_DEFLATED) as out:
    for source in ['to-RU', 'from-RU']:
        with zipfile.ZipFile(root / f'Ling-camera-{source}.zip') as pack:
            for file in pack.namelist():
                out.writestr(file, pack.read(file))
PYTHON
adb push "$RUNNER_TEMP/dialog.pcm" "$RUNNER_TEMP/Ling-dialog.zip" "$RUNNER_TEMP/Ling-camera-to-RU.zip" "$fixtures/"
adb shell "chown -R \$(stat -c %u:%g '$data') '$data/files' && restorecon -R '$data/files'"
# Isolate camera, UI and speech runs. Capture each outcome even when a native
# failure terminates a test process, and propagate every failure to the job.
failed=0
run_suite() {
    local group=$1
    shift
    local output="$RUNNER_TEMP/test-$group.log"
    echo "Running $group"
    adb logcat -c
    if ! adb shell am instrument --abi arm64-v8a -w "$@" "$pkg.test/androidx.test.runner.AndroidJUnitRunner" | tee "$output"; then
        failed=1
    fi
    if ! grep -Eq '^OK \([1-9][0-9]* tests?\)' "$output"; then
        failed=1
        adb logcat -d -b crash
        adb logcat -d --pid="$(adb logcat -d -s TestRunner:I | awk '/TestRunner: started:/ {print $3; exit}')" 2>/dev/null | tail -100 || true
    fi
    adb logcat -d -s LingCameraTest:I LingDialogTest:I AndroidRuntime:E TestRunner:E | tail -60
}
run_suite conversation -e class "$pkg.DialogDeviceTest#openStopAndLeaveTheConversation"
mkdir -p "$RUNNER_TEMP/dialog-screens"
for screen in dialog-start.png dialog-translation.png dialog-listening.png dialog-timeout.png; do
    if adb shell test -f "$fixtures/$screen"; then
        adb pull "$fixtures/$screen" "$RUNNER_TEMP/dialog-screens/"
    fi
done
run_suite camera -e package "$pkg" -e notClass "$pkg.DialogDeviceTest"
run_suite speech -e class "$pkg.DialogDeviceTest#realOfflineVoiceAndLanguagePacks"
exit "$failed"
