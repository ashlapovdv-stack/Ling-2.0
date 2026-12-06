#!/usr/bin/env bash
set -euo pipefail
pkg=com.ling20.translator
previous="$RUNNER_TEMP/previous.apk"
if [[ -s "$previous" ]]; then
    adb install "$previous"
    adb root
    adb wait-for-device
    data="/data/user/0/$pkg"
    adb shell "mkdir -p '$data/files/models' '$data/shared_prefs'"
    adb shell "echo 'model file retention check' > '$data/files/models/update-fixture'"
    adb shell "cat > '$data/shared_prefs/ling_preferences.xml'" <<'XML'
<?xml version="1.0" encoding="utf-8"?><map><string name="translation_history">[{"id":"test","source":"ENGLISH","target":"RUSSIAN","input":"water","output":"вода","createdAtMillis":1}]</string></map>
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
adb shell "mkdir -p /sdcard/Android/data/$pkg/files"
adb push "$RUNNER_TEMP/Ling-camera-to-RU.zip" "/sdcard/Android/data/$pkg/files/Ling-camera-to-RU.zip"
adb logcat -c
adb shell am instrument --abi arm64-v8a -w -e package "$pkg" "$pkg.test/androidx.test.runner.AndroidJUnitRunner" | tee "$RUNNER_TEMP/test.log"
adb logcat -d -b crash
adb logcat -d -s LingCameraTest:I AndroidRuntime:E TestRunner:E DEBUG:F | tail -140
grep -Eq '^OK \([1-9][0-9]* tests?\)' "$RUNNER_TEMP/test.log"
