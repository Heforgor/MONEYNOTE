#!/usr/bin/env bash
set -euo pipefail

[[ ${GITHUB_ACTIONS:-} == true && ${RUNNER_OS:-} == Linux ]]
apk=${1:?Release APK is required}
package=com.heforgor.moneynote
image='system-images;android-35;google_apis;x86_64'
logs="$RUNNER_TEMP/moneynote-smoke"
mkdir -p "$logs"

adb="$ANDROID_HOME/platform-tools/adb"
export ANDROID_SERIAL=emulator-5554
emulator_pid=
cleanup() {
    if [[ -n $emulator_pid ]]; then
        timeout 10s "$adb" logcat -d -b crash -v threadtime > "$logs/crash.log" 2>&1 || true
        timeout 10s "$adb" logcat -d -b main -b system -t 500 -v threadtime > "$logs/logcat.log" 2>&1 || true
        timeout 10s "$adb" emu kill >/dev/null 2>&1 || kill "$emulator_pid" 2>/dev/null || true
    fi
}
trap cleanup EXIT

test -c /dev/kvm
sudo chmod a+rw /dev/kvm
printf 'no\n' | avdmanager create avd --name moneynote-ci --package "$image" --force
"$ANDROID_HOME/emulator/emulator" -avd moneynote-ci -port 5554 -no-window \
    -no-snapshot -no-audio -no-boot-anim -gpu swiftshader_indirect \
    > "$logs/emulator.log" 2>&1 &
emulator_pid=$!

booted=false
for ((attempt = 0; attempt < 90; attempt++)); do
    kill -0 "$emulator_pid"
    if [[ $(timeout 4s "$adb" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r') == 1 ]] &&
        timeout 4s "$adb" shell cmd package list packages >/dev/null 2>&1; then
        booted=true
        break
    fi
    sleep 2
done
[[ $booted == true ]] || { echo "Emulator did not finish booting." >&2; exit 1; }

"$adb" shell input keyevent KEYCODE_WAKEUP
"$adb" shell wm dismiss-keyguard
timeout 60s "$adb" install "$apk"
timeout 30s "$adb" shell am start -W -n "$package/.MainActivity" | tee "$logs/launch.log"
grep -q '^Status: ok' "$logs/launch.log"

process_id=$(timeout 5s "$adb" shell pidof "$package" | tr -d '\r')
[[ -n $process_id ]]
assert_healthy() {
    local crashes events current
    crashes=$(timeout 8s "$adb" logcat -b crash -d -v brief)
    events=$(timeout 8s "$adb" logcat -b events -d -v brief -s am_anr)
    if grep -Fq "$package" <<< "$crashes$events"; then
        printf '%s\n%s\n' "$crashes" "$events" >&2
        return 1
    fi
    current=$(timeout 5s "$adb" shell pidof "$package" | tr -d '\r')
    [[ $current == "$process_id" ]] || { echo "MONEYNOTE stopped or restarted." >&2; return 1; }
}

screen="$logs/screen.xml"
find_nodes() {
    grep -o '<node [^>]*>' "$screen" | grep -F "package=\"$package\"" | grep -F "text=\"$1\""
}
wait_for_screen() {
    local label=$1
    for ((attempt = 0; attempt < 6; attempt++)); do
        assert_healthy
        if timeout 10s "$adb" shell uiautomator dump /sdcard/moneynote-smoke.xml >/dev/null 2>&1 &&
            timeout 5s "$adb" exec-out cat /sdcard/moneynote-smoke.xml > "$screen" &&
            find_nodes "$label" >/dev/null; then
            echo "Verified screen: $label"
            return 0
        fi
        sleep 1
    done
    echo "Expected screen element missing: $label" >&2
    return 1
}
tap_tab() {
    local node bounds='bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]"'
    node=$(find_nodes "$1")
    [[ $node != *$'\n'* && $node =~ $bounds ]]
    timeout 8s "$adb" shell input tap "$(((BASH_REMATCH[1]+BASH_REMATCH[3])/2))" \
        "$(((BASH_REMATCH[2]+BASH_REMATCH[4])/2))"
}

wait_for_screen '일일'
tap_tab '통계'
wait_for_screen '지출'
tap_tab '자산'
wait_for_screen '부채'
tap_tab '더보기'
wait_for_screen '설정관리'
assert_healthy
