#!/usr/bin/env bash
# Run only inside the disposable Android 10 Actions emulator.
set -euo pipefail
root="$PWD"
out="$root/navigation-evidence"
work="$(mktemp -d)"
mkdir -p "$out"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
export PATH="$(dirname "$(find "$ANDROID_HOME/cmdline-tools" -name sdkmanager | sort -V | tail -1)"):$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH"
sdkmanager 'emulator' 'platforms;android-34' 'build-tools;35.0.0' 'system-images;android-29;google_apis;x86_64'
export ANDROID_AVD_HOME="$work/avds"
export ANDROID_USER_HOME="$work/android-user"
mkdir -p "$ANDROID_AVD_HOME" "$ANDROID_USER_HOME"
echo no | avdmanager create avd -n navigation -p "$ANDROID_AVD_HOME/navigation.avd" -k 'system-images;android-29;google_apis;x86_64'
sudo setfacl -m "u:$(id -un):rw" /dev/kvm
emulator -avd navigation -no-window -no-boot-anim -no-audio -no-snapshot -gpu swiftshader_indirect >"$out/emulator.log" 2>&1 &
pid=$!
trap 'kill "$pid" 2>/dev/null || true' EXIT
deadline=$((SECONDS+300))
until [[ "$(timeout 3 adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" == 1 ]]; do
    if ! kill -0 "$pid" 2>/dev/null || ((SECONDS>=deadline)); then cat "$out/emulator.log"; exit 1; fi
    sleep 2
done
adb shell wm size 720x1600
adb shell wm density 160
adb shell settings put global animator_duration_scale 1
adb shell input keyevent 82
pkg=org.triprecorderng.preview
run_suite() {
    adb shell am instrument -w -e suite "$1" -e revision "$revision" "$pkg/org.triprecorderng.NavigationTest" | tee "$out/$2.txt"
    grep -Fq 'result=PASS' "$out/$2.txt"
}
baseline=1.1.0-dev.8
for revision in "$baseline" HEAD; do
    dir="$work/$revision"
    mkdir -p "$dir"
    git archive "$revision" src res assets build.sh | tar -x -C "$dir"
    sed 's/org.triprecorderng.DashboardPolicyTest/org.triprecorderng.NavigationTest/' tools/nismo-preview/AndroidManifest.xml >"$dir/AndroidManifest.xml"
    cp tools/navigation/NavigationTest.java "$dir/src/org/triprecorderng/"
    (cd "$dir" && bash build.sh)
    adb install "$dir/TripRecorderNG.apk"
    run_suite profile "profile-$revision"
    run_suite artwork "artwork-$revision"
    adb pull "/sdcard/Android/data/$pkg/files/." "$out/tabs-$revision"
    if [[ "$revision" == HEAD ]]; then
        run_suite regression regression
        adb shell settings put global animator_duration_scale 0
        run_suite disabled system-off
        adb shell settings put global animator_duration_scale 1
    fi
    adb uninstall "$pkg"
done
for png in "$out/tabs-$baseline/"*.png; do
    name="$(basename "$png")"
    cmp "$png" "$out/tabs-HEAD/$name"
    echo "PASS $name" >>"$out/artwork-comparison.txt"
done

# Same-device replacement of the actual CI-signed product with two persistent fixture records.
adb root
adb wait-for-device
adb install -g baseline/*.apk
pkg=com.evtriplog.app
launch() { adb shell am start -W -n "$pkg/org.triprecorderng.MainActivity" --ez skip_alert true; }
launch
db="/data/data/$pkg/databases/trips.db"
for _ in {1..20}; do adb shell test -f "$db" && break; sleep 1; done
adb shell am force-stop "$pkg"
query() { adb shell "sqlite3 '$db' \"$1\"" | tr -d '\r'; }
query "INSERT INTO trips(id,ended,distance_km) VALUES('motion-qa-trip',1,12.5)"
query "INSERT INTO charges(id,ended,kwh) VALUES('motion-qa-charge',1,7.25)"
adb install -r candidate/*.apk
launch
adb shell input keyevent KEYCODE_HOME
launch
test "$(query "SELECT distance_km FROM trips WHERE id='motion-qa-trip'")" = 12.5
test "$(query "SELECT kwh FROM charges WHERE id='motion-qa-charge'")" = 7.25
adb logcat -d -b crash >"$out/crash.log"
if grep -q 'FATAL EXCEPTION' "$out/crash.log"; then cat "$out/crash.log"; exit 1; fi
echo 'PASS signed Dev 8 update and background return with trip and charging records' | tee "$out/upgrade.txt"
adb install -r baseline/*.apk
launch
test "$(query "SELECT distance_km FROM trips WHERE id='motion-qa-trip'")" = 12.5
test "$(query "SELECT kwh FROM charges WHERE id='motion-qa-charge'")" = 7.25
echo 'PASS signed in-place return to Dev 8 with both fixture records' | tee "$out/rollback.txt"
