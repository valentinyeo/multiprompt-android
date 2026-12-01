#!/usr/bin/env bash
set -euo pipefail
feature=${1:?Usage: drive.sh feature-file.md}
scripts=$(cd "$(dirname "$0")" && pwd)
source "$scripts/../../../../tools/recorder-guard.sh"
RECORDER_STOP_SECONDS="${RECORDER_STOP_SECONDS:-60}"
node "$scripts/../../../../.github/scripts/pstack-verifier/coverage.cjs" journey "$feature"
: "${EVIDENCE:?Set evidence directory}"
: "${FIXTURE:?Set fixture directory}"
: "${EXPECTED_VERSION:?Set expected APK versionName}"
mkdir -p "$EVIDENCE"
exec > >(tee -a "$EVIDENCE/driver-transcript.txt") 2>&1
set -x
if [[ "${PIN_SCROLL_PROOF:-}" != true ]]; then
    sudo -u verifyssh env HOME=/home/verifyssh python3 /home/verifyssh/verify-seed.py check - < "$EVIDENCE/seed-counts.json" | tee "$EVIDENCE/seed-check.json"
fi
package=${VERIFY_PACKAGE:-dev.multiprompt.companion.debug}
step=0
product_checks=0
setup_failure=0
adb logcat -c
adb logcat -v threadtime > "$EVIDENCE/logcat-stream.txt" 2>&1 &
logcat_stream_pid=$!
recorder_pid=
recorder_client=
recording_client=
recording_pid=
link_blocked=false
reap_recorder() {
    local client=${1:-} device=${2:-}
    if [[ "$device" =~ ^[0-9]+$ ]]; then
        adb shell kill -2 "$device" >/dev/null 2>&1
    fi
    if ! recorder_wait_client "$client" "$RECORDER_STOP_SECONDS" recorder; then
        if [[ "$device" =~ ^[0-9]+$ ]]; then
            adb shell kill -9 "$device" >/dev/null 2>&1
        fi
        return 1
    fi
    return 0
}
restore_chat_link() {
    if [[ "$link_blocked" == true ]]; then
        sudo iptables -D INPUT -p tcp --dport 2222 -j DROP
        sudo iptables -D OUTPUT -p tcp --sport 2222 -j DROP
        link_blocked=false
    fi
}
dump_ui() {
    local attempt output
    rm -f "$EVIDENCE/current.xml"
    for attempt in 1 2 3; do
        output=$(timeout 30s adb exec-out sh -c 'rm -f /sdcard/verify-ui.xml; uiautomator dump /sdcard/verify-ui.xml >/dev/null 2>&1; cat /sdcard/verify-ui.xml 2>/dev/null; exit 0' 2>/dev/null) || return 1
        if [[ "$output" != *"<hierarchy"* ]]; then
            printf 'UI dump attempt %s returned no hierarchy\n' "$attempt" >&2
            continue
        fi
        printf '%s\n' "$output" > "$EVIDENCE/current.xml"
        return 0
    done
    return 1
}
shot() {
    dump_ui
    step=$((step + 1))
    cp "$EVIDENCE/current.xml" "$EVIDENCE/$(printf '%02d' "$step")-$1.xml"
    adb exec-out screencap -p > "$EVIDENCE/$(printf '%02d' "$step")-$1.png"
    if [[ "$feature" == session-favorites.md ]]; then
        python3 - "$EVIDENCE/$(printf '%02d' "$step")-$1.png" "$EVIDENCE/$(printf '%02d' "$step")-$1.xml" "$package" <<'PYCAPTURE'
import struct
import sys
import xml.etree.ElementTree as ET
from pathlib import Path
image = Path(sys.argv[1]).read_bytes()
assert len(image) > 24 and image[:8] == b'\x89PNG\r\n\x1a\n'
assert all(size >= 100 for size in struct.unpack('>II', image[16:24]))
root = ET.parse(sys.argv[2]).getroot()
if '-favorites-' in sys.argv[2]:
    assert any(node.get('package') == sys.argv[3] for node in root.iter('node'))
PYCAPTURE
    fi
}
finish() {
    code=$?
    trap - EXIT
    set +e
    set +x
    break_it_failure "$code"
    restore_chat_link
    break_it_restore
    {
        date +%T.%N
        timeout 10s adb shell top -b -n 1 -m 15
        timeout 10s adb shell dumpsys meminfo
        timeout 10s adb shell dumpsys activity processes | grep -i "anr\|crash\|not responding"
        uptime
        free -m
        ps -eo pid,pcpu,pmem,args --sort=-pcpu | head -8
        pgrep -a qemu
        adb devices
        sudo dmesg | grep -iE "segfault|qemu|oom|killed process" | tail -20
        ls -la /tmp/android-runner /var/crash /var/lib/systemd/coredump
        sudo coredumpctl list --no-pager
        sudo journalctl --no-pager -n 40 -g "qemu|coredump|apport"
    } > "$EVIDENCE/load-at-exit.txt" 2>&1
    sudo cat /home/verifyssh/commands.log > "$EVIDENCE/commands.txt" 2>/dev/null
    if [[ "$feature" == session-routing.md ]]; then
        sudo cat /home/verifyssh/canary-raw.bin > "$EVIDENCE/canary-raw-final.bin" 2>/dev/null
        sudo cat /home/verifyssh/canary-receipts.txt > "$EVIDENCE/canary-receipts-final.txt" 2>/dev/null
        sudo cat /home/verifyssh/other-receipts.txt > "$EVIDENCE/session-b-receipts-final.txt" 2>/dev/null
    fi
    sudo -u verifyssh tmux capture-pane -pt "${fixture_session:-verify-session}" > "$EVIDENCE/tmux-final.txt" 2>/dev/null
    if [[ "$recorder_client" =~ ^[0-9]+$ ]]; then
        if [[ "$feature" == session-routing.md && "$recorder_pid" =~ ^[0-9]+$ ]] && ! adb shell kill -0 "$recorder_pid"; then code=1; fi
        reap_recorder "$recorder_client" "${recorder_pid:-}" || code=1
        if ! adb pull /sdcard/chat-catchup.mp4 "$EVIDENCE/chat-catchup.mp4" || [[ ! -s "$EVIDENCE/chat-catchup.mp4" ]]; then code=1; fi
        recorder_client=
    fi
    if [[ "$recording_client" =~ ^[0-9]+$ ]]; then
        reap_recorder "$recording_client" || code=1
        recording_client=
    fi
    if [[ "$recording_pid" =~ ^[0-9]+$ ]]; then
        reap_recorder "$recording_pid" || code=1
        recording_pid=
    fi
    shot "exit-$code"
    timeout 15s adb logcat -d > "$EVIDENCE/logcat.txt"
    kill "$logcat_stream_pid" 2>/dev/null
    if [[ "$code" != 0 && "$product_checks" == 1 && "$setup_failure" != 1 ]]; then
        printf 'PRODUCT_ASSERTION_FAILED\n' | tee "$EVIDENCE/failure-class.txt"
    elif [[ "$code" != 0 ]]; then
        printf 'SETUP_FAILED\n' | tee "$EVIDENCE/failure-class.txt"
    fi
    printf 'DRIVER EXIT: %s\n' "$code"
    exit "$code"
}
trap finish EXIT
if [[ "$feature" == session-routing.md && "$package" == dev.multiprompt.companion.debug ]]; then
    [[ "${GITHUB_ACTIONS:-}" == true && "$(adb get-serialno)" == emulator-* ]]
    : > "$FIXTURE/recorder.pid"
    adb shell 'screenrecord --time-limit 0 --bit-rate 2000000 /sdcard/chat-catchup.mp4 & echo $!; wait' > "$FIXTURE/recorder.pid" &
    recorder_client=$!
    for attempt in {1..30}; do
        recorder_pid=$(head -1 "$FIXTURE/recorder.pid" | tr -d '\r')
        [[ "$recorder_pid" =~ ^[0-9]+$ ]] && break
        sleep 1
    done
    [[ "$recorder_pid" =~ ^[0-9]+$ ]]
fi
session_name() {
    [[ -f "$EVIDENCE/seed-counts.json" ]] || return 1
    jq -er --arg name "${1#Session row }" '.session_names | if index($name) != null then $name elif $name == "verify-session" and index("live-verify-session") != null then "live-verify-session" else empty end' "$EVIDENCE/seed-counts.json"
}
select_node() {
    local mode=$1 value=$2 session=
    if [[ "$mode" =~ ^(contains|text|desc)$ ]]; then
        session=$(session_name "$value") || session=
        if [[ -n "$session" && "$mode" == contains ]]; then mode=text; fi
    fi
    dump_ui || return
    if [[ -n "$session" ]] &&
        python3 "$scripts/ui.py" "$EVIDENCE/current.xml" text Inbox >/dev/null 2>&1; then
        mode=desc
        value="Session row $session"
        tap_node "$mode" "$value" reveal || return
    fi
    python3 "$scripts/ui.py" "$EVIDENCE/current.xml" "$mode" "$value"
}
tap_node() {
    local attempt action x1 y1 x2 y2 direction plan before px py taps=0 session= expected=${4:-}
    if [[ "$1" =~ ^(text|desc)$ ]]; then session=$(session_name "$2") || session=; fi
    for attempt in {1..24}; do
        dump_ui || return
        if [[ -n "$expected" ]] && python3 "$scripts/ui.py" "$EVIDENCE/current.xml" text "$expected" >/dev/null 2>&1; then return 0; fi
        if (( taps > 0 )) && [[ -z "$expected" && "$(sha256sum "$EVIDENCE/current.xml")" != "$before" ]]; then return 0; fi
        if [[ -n "$session" ]] &&
            python3 "$scripts/ui.py" "$EVIDENCE/current.xml" text Inbox >/dev/null 2>&1; then
            set -- desc "Session row $session" "${3:-tap}"
        fi
        direction=forward
        if (( attempt > 12 )); then direction=backward; fi
        plan=$(python3 "$scripts/ui.py" "$EVIDENCE/current.xml" "reach-$1" "$2" "$direction") || return
        read -r action x1 y1 x2 y2 <<< "$plan"
        if [[ "$action" == tap && "${3:-tap}" == reveal ]]; then return; fi
        case "$action" in
            tap)
                px=$x1
                py=$y1
                dump_ui || return
                if ! plan=$(python3 "$scripts/ui.py" "$EVIDENCE/current.xml" "confirm-$1" "$2" "$direction"); then
                    printf 'JOURNEY_TAP_MOVED: %s: the label left the tap point before the tap; reading the screen again\n' "$2" >&2
                    continue
                fi
                read -r action x1 y1 x2 y2 <<< "$plan"
                if [[ "$action" == swipe ]]; then
                    adb shell input swipe "$x1" "$y1" "$x2" "$y2" 500
                    continue
                fi
                if [[ "$x1 $y1" != "$px $py" ]]; then
                    printf 'JOURNEY_TAP_RESOLVED: %s moved from %s %s to %s %s before the tap\n' "$2" "$px" "$py" "$x1" "$y1" >&2
                fi
                before=$(sha256sum "$EVIDENCE/current.xml")
                adb shell input tap "$x1" "$y1" || return
                dump_ui || return
                if [[ "${3:-tap}" == once ]]; then return 0; fi
                if [[ -n "$expected" ]]; then
                    if python3 "$scripts/ui.py" "$EVIDENCE/current.xml" text "$expected" >/dev/null 2>&1; then return 0; fi
                elif [[ "$(sha256sum "$EVIDENCE/current.xml")" != "$before" ]]; then
                    return 0
                fi
                taps=$((taps + 1))
                if (( taps == 4 )); then
                    printf 'JOURNEY_TAP_UNCHANGED: %s after four taps; checking the journey state next\n' "$2" >&2
                    return 0
                fi
                ;;
            swipe) adb shell input swipe "$x1" "$y1" "$x2" "$y2" 500 ;;
            *) return 1 ;;
        esac
    done
    printf 'JOURNEY_ACTION_UNREACHABLE: %s: not reachable after 24 scrolls in the active container\n' "$2" >&2
    return 1
}
tap_text() { tap_node text "$1" tap "${2:-}"; }
tap_desc() { tap_node desc "$1"; }
hold_text() {
    local point x y
    dump_ui || return
    point=$(python3 tools/message-reply/state.py point "$EVIDENCE/current.xml" "$1") || return
    read -r x y <<< "$point"
    adb shell input swipe "$x" "$y" "$x" "$y" 800
}
browser_handoff() {
    local action=$1 evidence=$2 resolved attempt
    resolved=$(adb shell cmd package resolve-activity --brief --user 0 \
        -a android.intent.action.VIEW -c android.intent.category.BROWSABLE \
        -d https://account.multiprompt.dev/login | tr -d '\r' | tail -1)
    [[ "$resolved" == */* && "$resolved" != android/* ]]
    tap_text "$action"
    for attempt in {1..30}; do
        if adb shell dumpsys activity activities | python3 "$scripts/browser-handoff.py" "$resolved" "$package" > "$EVIDENCE/$evidence.txt"; then
            shot "$evidence"
            return
        fi
        sleep 1
    done
    printf 'Timed out waiting for the resolved authorization browser\n' >&2
    return 1
}
dismiss_system_anr() {
    if grep -Fq "responding" "$EVIDENCE/current.xml" 2>/dev/null &&
        python3 "$scripts/ui.py" "$EVIDENCE/current.xml" contains "isn't responding" >/dev/null 2>&1; then
        printf 'System ANR dialog dismissed with Wait\n' | tee -a "$EVIDENCE/system-anr.txt"
        point=$(python3 "$scripts/ui.py" "$EVIDENCE/current.xml" text Wait)
        read -r x y <<< "$point"
        adb shell input tap "$x" "$y"
    fi
}
doctor() {
    local attempt
    setup_failure=1
    for attempt in 1 2 3; do
        dump_ui
        dismiss_system_anr
        if "$scripts/doctor.sh"; then break; fi
        printf 'Doctor attempt %s failed\n' "$attempt" | tee -a "$EVIDENCE/doctor-retries.txt"
        [[ "$attempt" -lt 3 ]]
        sleep 3
    done
    local network_restarted=0
    for attempt in {1..90}; do
        if "$scripts/ssh-ready.sh"; then
            setup_failure=0
            return
        fi
        if (( attempt == 30 && network_restarted == 0 )); then
            network_restarted=1
            adb shell cmd connectivity airplane-mode enable || true
            sleep 3
            adb shell cmd connectivity airplane-mode disable || true
            adb shell svc wifi enable || true
            adb shell svc data enable || true
            printf 'NETWORK_RESTARTED\n' | tee -a "$EVIDENCE/network-wait.txt"
        fi
        printf 'Emulator network not up yet, attempt %s/90\n' "$attempt" | tee -a "$EVIDENCE/network-wait.txt"
        sleep 2
    done
    printf 'BLOCKED: emulator cannot reach 10.0.2.2\n' >&2
    return 1
}
wait_for_text() {
    local attempt=0 deadline=$((SECONDS + ${3:-0}))
    while (( ${3:-0} > 0 ? SECONDS < deadline : attempt < 30 )); do
        attempt=$((attempt + 1))
        if select_node contains "$1" >/dev/null 2>&1; then return; fi
        dismiss_system_anr
        sleep "${2:-1}"
    done
    printf 'Timed out waiting for %s\n' "$1" >&2
    return 1
}
clear_field() {
    if [[ "${2:-}" != focus-proven ]]; then
        select_node focused-field '' >/dev/null || return
    fi
    adb shell input keycombination -t 100 KEYCODE_CTRL_LEFT KEYCODE_A || return
    adb shell input keyevent KEYCODE_DEL || return
    dump_ui || return
    if ! python3 "$scripts/ui.py" "$EVIDENCE/current.xml" field-value "$1" ''; then
        printf 'JOURNEY_FIELD_CLEAR_FAILED: %s: select-all/delete did not empty the focused field; no text typed\n' "$1" >&2
        return 1
    fi
}
fill() {
    local value=${2//%s/ } index character
    tap_node field "$1" || return
    select_node focused-field "$1" >/dev/null || return
    clear_field "$1" focus-proven || return
    for ((index=0; index<${#value}; index++)); do
        character=${value:index:1}
        if [[ "$character" == ' ' ]]; then character=%s; fi
        adb shell input text "$character" || return
    done
    dump_ui || return
    if ! python3 "$scripts/ui.py" "$EVIDENCE/current.xml" field-value "$1" "${2//%s/ }"; then
        printf 'JOURNEY_FIELD_INPUT_FAILED: %s: typed text did not equal the requested value\n' "$1" >&2
        return 1
    fi
    adb shell input keyevent KEYCODE_BACK
}
source "$scripts/../../../../tools/android-break-it/drive.sh"
source "$scripts/real-chat-screen.sh"

scroll_to_newest() {
    local attempt
    for attempt in {1..8}; do
        if select_node desc-prefix 'Jump to newest' >/dev/null 2>&1; then
            tap_node desc-prefix 'Jump to newest'
            sleep 1
        else
            return 0
        fi
    done
}
wait_for_absence() {
    local attempt
    for attempt in {1..30}; do
        if select_node "${2:-absent}" "$1" >/dev/null 2>&1; then return; fi
        sleep 1
    done
    printf 'Timed out waiting for absence of %s\n' "$1" >&2
    return 1
}
relaunch_app() {
    local expected=${1:-Inbox}
    adb shell am force-stop "$package"
    adb shell am start -W -n "$package/dev.multiprompt.companion.MainActivity"
    for attempt in {1..30}; do
        printf 'Relaunch navigation attempt %s/30\n' "$attempt"
        dump_ui
        if python3 "$scripts/ui.py" "$EVIDENCE/current.xml" contains "$expected" >/dev/null 2>&1; then break; fi
        if python3 "$scripts/ui.py" "$EVIDENCE/current.xml" text 'Use without account (debug)' >/dev/null 2>&1; then
            tap_text 'Use without account (debug)'
            break
        fi
        sleep 1
    done
    wait_for_text "$expected"
    doctor
    if [[ "$expected" == Inbox ]]; then tap_text All; fi
}
refresh_inbox() {
    tap_desc 'Session list actions'
    tap_text Refresh
}
require_dismissed() {
    local attempt connections_before=$1 connections_after
    for attempt in {1..12}; do
        dump_ui
        python3 "$scripts/ui.py" "$EVIDENCE/current.xml" contains Inbox
        python3 "$scripts/ui.py" "$EVIDENCE/current.xml" absent 'SSH host key changed'
        python3 "$scripts/ui.py" "$EVIDENCE/current.xml" absent 'Not now'
        sleep 1
    done
    connections_after=$(sudo awk '/Connection from / {n++} END {print n+0}' "$FIXTURE/sshd.log")
    (( connections_after > connections_before ))
}
wait_receipt() {
    local attempt
    for attempt in {1..30}; do
        if sudo grep -Fx "$1" /home/verifyssh/receipts.txt; then return; fi
        sleep 1
    done
    return 1
}
launcher_icon() {
    adb shell dumpsys package "$package" > "$EVIDENCE/package.txt"
    sed -n 's/^[[:space:]]*versionName=//p' "$EVIDENCE/package.txt" | grep -Fx "$EXPECTED_VERSION"
    adb shell input keyevent KEYCODE_HOME
    sleep 3
    dump_ui
    if ! python3 "$scripts/launcher-icon.py" home "$EVIDENCE/current.xml"; then
        local size w h x y attempt
        size=$(adb shell wm size | grep -Eo '[0-9]+x[0-9]+' | tail -1)
        w=${size%x*}
        h=${size#*x}
        adb shell input swipe $((w / 2)) $((h * 7 / 10)) $((w / 2)) $((h / 4)) 500
        sleep 2
        for attempt in {1..8}; do
            dump_ui
            if python3 "$scripts/launcher-icon.py" find "$EVIDENCE/current.xml"; then break; fi
            adb shell input swipe $((w / 2)) $((h * 7 / 10)) $((w / 2)) $((h / 4)) 500
            sleep 2
        done
        shot launcher-drawer
        python3 "$scripts/launcher-icon.py" check "$EVIDENCE/current.xml" "$EVIDENCE/$(printf '%02d' "$step")-launcher-drawer.png" "$EVIDENCE/launcher-icon-crop.png" "$EVIDENCE/launcher-icon-result.json"
        read -r x y < <(python3 "$scripts/launcher-icon.py" position "$EVIDENCE/current.xml")
        adb shell input touchscreen draganddrop "$x" "$y" $((w / 2)) $((h / 2)) 1800
        adb shell input keyevent KEYCODE_HOME
        sleep 2
    fi
    shot launcher-home-icon
    python3 "$scripts/launcher-icon.py" home "$EVIDENCE/current.xml"
    python3 "$scripts/launcher-icon.py" check "$EVIDENCE/current.xml" "$EVIDENCE/$(printf '%02d' "$step")-launcher-home-icon.png" "$EVIDENCE/launcher-icon-crop.png" "$EVIDENCE/launcher-icon-result.json"
    local aapt2 icon_file monochrome_file
    aapt2=$(find "$ANDROID_HOME/build-tools" -name aapt2 | sort | tail -1)
    "$aapt2" dump resources "$VERIFY_APK" > "$EVIDENCE/apk-resources.txt"
    icon_file=$(python3 "$scripts/launcher-icon.py" resource-file "$EVIDENCE/apk-resources.txt" mipmap/ic_launcher)
    "$aapt2" dump xmltree --file "$icon_file" "$VERIFY_APK" | tee "$EVIDENCE/adaptive-icon-tree.txt"
    grep -q 'monochrome' "$EVIDENCE/adaptive-icon-tree.txt"
    monochrome_file=$(python3 "$scripts/launcher-icon.py" resource-file "$EVIDENCE/apk-resources.txt" drawable/ic_launcher_monochrome)
    "$aapt2" dump xmltree --file "$monochrome_file" "$VERIFY_APK" > "$EVIDENCE/monochrome-icon-tree.txt"
    grep -q 'E: vector' "$EVIDENCE/monochrome-icon-tree.txt"
    printf 'ANDROID_LAUNCHER_ROBOT_ICON_PROVEN\n'
}

adb shell settings put global hide_error_dialogs 1
adb shell am start -W -n "$package/dev.multiprompt.companion.MainActivity"
product_checks=1
if [[ "$feature" == launcher-icon.md ]]; then
    wait_for_text 'Sign in to see your servers, workspaces and sessions.'
    break_it_screen 'Sign in to see your servers, workspaces and sessions.'
    launcher_icon
    exit 0
fi
if [[ "$package" == dev.multiprompt.companion || "$package" == dev.multiprompt.companion.m3 ]]; then
    if [[ "$package" == dev.multiprompt.companion.m3 ]]; then [[ "$feature" == settings-navigation.md || "$feature" == chat-shared.md || "$feature" == chat-resync.md || "$feature" == session-favorites.md || "$feature" == chat-queued.md || "$feature" == session-routing.md ]]; fi
    [[ "$feature" == settings-navigation.md || "$feature" == chat-queued.md || "$feature" == chat-choices.md || "$feature" == chat-reactions.md || "$feature" == chat-working.md || "$feature" == terminal.md || "$feature" == robot-faces.md || "$feature" == chat-cancel.md || "$feature" == session-gestures.md || "$feature" == session-summaries.md || "$feature" == chat-shared.md || "$feature" == chat-resync.md || "$feature" == session-favorites.md || "$feature" == session-routing.md || "$feature" == update-card.md ]]
    wait_for_text Inbox
    doctor
else
    wait_for_text 'Sign in to see your servers, workspaces and sessions.'
    doctor
    dump_ui
    python3 "$scripts/ui.py" "$EVIDENCE/current.xml" version "$EXPECTED_VERSION" > "$EVIDENCE/version-label.txt"
    shot sign-in
    break_it_screen 'Sign in to see your servers, workspaces and sessions.'
fi
if [[ "$feature" == sign-in.md ]]; then
    browser_handoff 'Sign in' access-browser
    printf 'SIGN-IN HANDOFF VERIFIED; OTP completion is NOT verified\n'
    exit 0
fi
if [[ "$package" == dev.multiprompt.companion.debug ]]; then tap_text 'Use without account (debug)'; fi
wait_for_text Inbox
if [[ "$feature" == settings-navigation.md ]]; then
    adb shell am force-stop "$package"
    setup_failure=1
    adb shell am instrument -w -e mode workspace-colors-seed dev.multiprompt.verification/dev.multiprompt.verification.Seed > "$EVIDENCE/workspace-colors-seed.txt"
    grep -F 'ISOLATED_WORKSPACE_COLORS_SEEDED' "$EVIDENCE/workspace-colors-seed.txt"
    setup_failure=0
    relaunch_app
    wait_for_text Inbox
    tap_desc 'Session list actions'
    tap_text Settings 'Session list settings'
    wait_for_text 'Session list settings' 1 90
    for attempt in {1..6}; do
        if python3 "$scripts/ui.py" "$EVIDENCE/current.xml" contains Auto >/dev/null 2>&1; then break; fi
        read -r x1 y1 x2 y2 < <(python3 "$scripts/ui.py" "$EVIDENCE/current.xml" scroll-back "")
        adb shell input swipe "$x2" "$y2" "$x1" "$y1" 400
        dump_ui
    done
    wait_for_text 'Workspace colors' 1 90
    shot settings-workspace-colors
    adb shell input keyevent KEYCODE_BACK
    wait_for_text Inbox
    shot settings-home
    tap_desc 'Session list actions'
    dump_ui
    if ! python3 "$scripts/ui.py" "$EVIDENCE/current.xml" absent Hosts || ! python3 "$scripts/ui.py" "$EVIDENCE/current.xml" absent Workspaces; then
        echo SETTINGS_NAVIGATION_RETIRED_DESTINATION | tee "$EVIDENCE/settings-baseline.txt"
        exit 1
    fi
    tap_text Settings
    dump_ui
    if ! python3 "$scripts/ui.py" "$EVIDENCE/current.xml" contains 'Host mapping'; then
        echo SETTINGS_NAVIGATION_MISSING_HOST_MAPPING | tee "$EVIDENCE/settings-baseline.txt"
        exit 1
    fi
    python3 "$scripts/ui.py" "$EVIDENCE/current.xml" contains 'Switch / renew login'
    python3 "$scripts/ui.py" "$EVIDENCE/current.xml" contains 'Sign out'
    python3 "$scripts/ui.py" "$EVIDENCE/current.xml" contains Update
    shot settings-preferences
    for attempt in {1..5}; do
        dump_ui
        if python3 "$scripts/ui.py" "$EVIDENCE/current.xml" text 'Default Reader font size' >/dev/null 2>&1 &&
            python3 "$scripts/ui.py" "$EVIDENCE/current.xml" text Large >/dev/null 2>&1; then break; fi
        read -r x1 y1 x2 y2 < <(python3 "$scripts/ui.py" "$EVIDENCE/current.xml" scroll-back "")
        adb shell input swipe "$x2" "$y2" "$x1" "$y1" 500
    done
    dump_ui
    python3 "$scripts/ui.py" "$EVIDENCE/current.xml" text 'Default Reader font size'
    python3 "$scripts/ui.py" "$EVIDENCE/current.xml" text Large
    shot settings-preferences-bottom
    for attempt in {1..5}; do
        if select_node text Update >/dev/null 2>&1; then break; fi
        read -r x1 y1 x2 y2 < <(python3 "$scripts/ui.py" "$EVIDENCE/current.xml" scroll-back "")
        adb shell input swipe "$x1" "$y1" "$x2" "$y2" 500
    done
    tap_text Update
    wait_for_text 'App updates'
    adb shell input keyevent KEYCODE_BACK
    wait_for_text Inbox
fi
tap_text All
seed_host() {
    setup_failure=1
    adb shell am force-stop "$package"
    set +x
    local key
    key=$(base64 -w0 "$FIXTURE/user-key")
    if [[ "$package" == dev.multiprompt.companion.debug ]]; then
        adb shell "am instrument -w -e class dev.multiprompt.companion.account.SeedHostDeviceTest#importsCliHostFixture -e host_label '$1' -e ssh_host '$2' -e ssh_port '$3' -e ssh_user '$4' -e ssh_private_key '$key' $package.test/androidx.test.runner.AndroidJUnitRunner" > "$EVIDENCE/host-seed.txt"
        grep -F 'OK (1 test)' "$EVIDENCE/host-seed.txt"
    else
        adb shell "am instrument -w -e mode host-seed -e host_label '$1' -e ssh_host '$2' -e ssh_port '$3' -e ssh_user '$4' -e ssh_private_key '$key' dev.multiprompt.verification/dev.multiprompt.verification.Seed" > "$EVIDENCE/host-seed.txt"
        grep -F 'ISOLATED_HOST_SEEDED' "$EVIDENCE/host-seed.txt"
        grep -F 'INSTRUMENTATION_CODE: -1' "$EVIDENCE/host-seed.txt"
    fi
    set -x
    if [[ "$feature" == hosts-retired.md ]]; then
        grep -F 'OK (1 test)' "$EVIDENCE/host-seed.txt"
        cp "$EVIDENCE/host-seed.txt" "$EVIDENCE/retired-profile-present.txt"
    fi
    setup_failure=0
    relaunch_app "${5:-Trust $1?}"
}
if [[ "$feature" == hosts-retired.md ]]; then
    retired=45.151.123.11
    sudo iptables -I OUTPUT -d "$retired" -p tcp -j REJECT --reject-with tcp-reset
    sudo iptables -S OUTPUT > "$EVIDENCE/retired-address-blocked.txt"
    seed_host 'Inne CRO' "$retired" 22 valentin Inbox
    for attempt in {1..10}; do
        dump_ui
        python3 "$scripts/ui.py" "$EVIDENCE/current.xml" contains Inbox
        python3 "$scripts/ui.py" "$EVIDENCE/current.xml" lacks unreachable
        python3 "$scripts/ui.py" "$EVIDENCE/current.xml" lacks 'Inne CRO'
        sleep 1
    done
    adb shell am force-stop "$package"
    adb shell am instrument -w -e class dev.multiprompt.companion.account.SeedHostDeviceTest#importsCliHostFixture \
        -e verify_retired_absent true "$package.test/androidx.test.runner.AndroidJUnitRunner" > "$EVIDENCE/retired-profile-absent.txt"
    grep -F 'OK (1 test)' "$EVIDENCE/retired-profile-absent.txt"
    relaunch_app
    tap_desc 'Session list actions'
    tap_text Settings
    tap_text 'Host mapping'
    wait_for_text '2 · Inne CRO: Not mapped'
    python3 "$scripts/ui.py" "$EVIDENCE/current.xml" lacks "$retired"
    shot retired-host-removed
    sudo iptables -L OUTPUT -v -n > "$EVIDENCE/retired-address-attempts.txt"
    printf 'RETIRED HOST REMOVED ON RELAUNCH VERIFIED\n'
    exit 0
fi
seed_host Verify 10.0.2.2 2222 verifyssh
wait_for_text 'Trust Verify?'
shot compare-host-key
fingerprint=$(cat "$EVIDENCE/host-fingerprint.txt")
grep -F "ssh-ed25519 $fingerprint" "$EVIDENCE/current.xml"
if sudo grep -q 'Accepted publickey' "$FIXTURE/sshd.log"; then
    printf 'FAIL: authentication occurred before explicit trust\n' >&2
    exit 1
fi
tap_text 'Trust and connect'
wait_for_text Inbox
tap_text All
if [[ "$feature" == session-fresh-start.md ]]; then
    if ! wait_for_text live-fresh-start-3000; then
        printf 'Trusted host did not expose live-fresh-start-3000 in All\n' | tee -a "$EVIDENCE/trust-retries.txt"
        shot trust-retry-1
        exit 1
    fi
elif [[ "$feature" == multibot-reader.md ]]; then
    if ! wait_for_text 'Android antigravity'; then
        printf 'Trusted host did not auto-detect the Multibot daemon in All\n' | tee -a "$EVIDENCE/trust-retries.txt"
        shot trust-retry-1
        exit 1
    fi
elif ! wait_for_text verify-session; then
    printf 'Trusted host did not expose verify-session in All\n' | tee -a "$EVIDENCE/trust-retries.txt"
    shot trust-retry-1
    exit 1
fi
shot sessions
break_it_ready
real_chat_step

if [[ "$feature" == multibot-reader.md ]]; then
    source tools/multibot-reader/drive.sh
    exit 0
fi

if [[ "$feature" == live-chat-freshness.md ]]; then
    source "$scripts/live-chat-freshness-drive.sh"
    live_chat_freshness
    exit 0
fi

if [[ "$feature" == session-favorite-dot.md ]]; then
    [[ "$package" == dev.multiprompt.companion.debug ]]
    wait_for_text verify-keep
    dot_check() {
        local mode=$1 path=$2
        case "$mode" in
            starred)
                python3 "$scripts/mpa" read --xml "$path" --select desc --value 'Session favorite dot' >/dev/null
                python3 "$scripts/mpa" read --xml "$path" --select desc --value 'Session favorite dot' --inside verify-session
                python3 "$scripts/mpa" read --xml "$path" --select desc-absent --value 'Session favorite dot' --inside verify-keep
                ;;
            search)
                python3 "$scripts/mpa" read --xml "$path" --select absent --value verify-keep >/dev/null
                python3 "$scripts/mpa" read --xml "$path" --select text --value '1 result across all splits' >/dev/null
                python3 "$scripts/mpa" read --xml "$path" --select desc --value 'Session favorite dot' --inside 'Session row verify-session'
                ;;
            plain)
                python3 "$scripts/mpa" read --xml "$path" --select desc-absent --value 'Session favorite dot' >/dev/null
                python3 "$scripts/mpa" read --xml "$path" --select visible --value verify-session >/dev/null
                python3 "$scripts/mpa" read --xml "$path" --select visible --value verify-keep
                ;;
            favorites)
                python3 "$scripts/mpa" read --xml "$path" --select desc-absent --value 'Session favorite dot' >/dev/null
                python3 "$scripts/mpa" read --xml "$path" --select absent --value verify-keep >/dev/null
                python3 "$scripts/mpa" read --xml "$path" --select visible --value verify-session
                ;;
        esac
    }
    wait_dot() {
        local mode=$1 attempt
        for attempt in {1..30}; do
            dump_ui
            if dot_check "$mode" "$EVIDENCE/current.xml" >/dev/null; then return 0; fi
            sleep 1
        done
        printf 'Timed out waiting for favorite dot mode %s\n' "$mode" >&2
        return 1
    }
    prove_dot() {
        local mode=$1 name=$2
        wait_dot "$mode"
        shot "$name"
        dot_check "$mode" "$EVIDENCE/$(printf '%02d' "$step")-$name.xml" | tee "$EVIDENCE/$name.json"
    }
    open_session_menu() {
        local label=$1 row_x row_y
        read -r row_x row_y <<< "$(select_node text verify-session)"
        adb shell input swipe "$row_x" "$row_y" "$row_x" "$row_y" 1000
        wait_for_text "$label"
    }
    prove_dot plain favorite-dot-before
    setup_failure=1
    python3 -m http.server 8788 > "$FIXTURE/offline-proxy.log" 2>&1 &
    echo "$!" > "$FIXTURE/offline-proxy.pid"
    adb shell settings put global http_proxy 10.0.2.2:8788
    [[ "$(adb shell settings get global http_proxy | tr -d '\r')" == 10.0.2.2:8788 ]]
    python3 - <<'PYPROXY'
import socket
import time
for attempt in range(20):
    try:
        with socket.create_connection(("127.0.0.1", 8788), timeout=1) as connection:
            connection.sendall(b"CONNECT fixture.invalid:443 HTTP/1.1\r\nHost: fixture.invalid\r\n\r\n")
            assert b" 501 " in connection.recv(1024).split(b"\r\n", 1)[0]
        break
    except OSError:
        if attempt == 19:
            raise
        time.sleep(0.1)
PYPROXY
    adb shell am force-stop "$package"
    setup_failure=1
    adb shell am instrument -w -e class dev.multiprompt.companion.account.FavoriteDotSeedTest#seedsOfflineFavoriteLayout \
        -e mode favorite-dot-seed \
        "$package.test/androidx.test.runner.AndroidJUnitRunner" | tr -d '\r' > "$EVIDENCE/favorite-dot-seed.txt"
    grep -F 'OK (1 test)' "$EVIDENCE/favorite-dot-seed.txt"
    if grep -F 'FAILURES' "$EVIDENCE/favorite-dot-seed.txt"; then
        printf 'Favorite dot seed failed\n' >&2
        exit 1
    fi
    setup_failure=0
    relaunch_app
    wait_for_text verify-session
    wait_for_text verify-keep
    prove_dot starred favorite-dot-all
    tap_desc 'Search sessions'
    fill 'Search all sessions' verify-session
    wait_for_text '1 result across all splits'
    prove_dot search favorite-dot-search
    tap_desc 'Close session search'
    wait_for_absence 'Search all sessions'
    tap_text Fixture
    wait_for_text verify-session
    wait_for_text verify-keep
    prove_dot starred favorite-dot-workspace
    tap_text Favorites
    wait_for_text verify-session
    prove_dot favorites favorite-dot-favorites
    open_session_menu Unfavorite
    tap_text Unfavorite
    tap_text All
    wait_for_text verify-session
    wait_for_text verify-keep
    prove_dot plain favorite-dot-unstarred
    tap_text Favorites
    wait_for_text 'No starred sessions'
    wait_for_absence verify-session
    tap_text All
    open_session_menu Favorite
    tap_text Favorite
    prove_dot starred favorite-dot-restarred
    tap_text Favorites
    wait_for_text verify-session
    prove_dot favorites favorite-dot-favorites-again
    if [[ -f /home/verifyssh/receipts.txt ]] && sudo grep -F 'VERIFY_RECEIVED:' /home/verifyssh/receipts.txt; then
        printf 'Starred-dot journey sent text to the host\n' >&2
        exit 1
    fi
    if [[ -f /home/verifyssh/keep-receipts.txt ]] && sudo grep -F 'VERIFY_RECEIVED:' /home/verifyssh/keep-receipts.txt; then
        printf 'Starred-dot journey sent text to the host\n' >&2
        exit 1
    fi
    sudo grep 'Accepted publickey for verifyssh' "$FIXTURE/sshd.log" > "$EVIDENCE/ssh-auth.txt"
    printf 'FAVORITE_DOT_OK\n' | tee "$EVIDENCE/favorite-dot-result.txt"
    exit 0
fi

if [[ "$feature" == settings-navigation.md ]]; then
    tap_desc 'Session list actions'
    tap_text Settings
    tap_text 'Host mapping'
    wait_for_text 'Desktop tmux hosts'
    tap_text '1 · Contabo UK: Not mapped'
    tap_text 'Verify · verifyssh@10.0.2.2'
    wait_for_text '1 · Contabo UK: Verify (verifyssh)'
    shot mapping-explicit
    tap_text Done
    adb shell input keyevent KEYCODE_BACK
    relaunch_app
    tap_desc 'Session list actions'
    tap_text Settings
    tap_text 'Host mapping'
    wait_for_text '1 · Contabo UK: Verify (verifyssh)'
    shot mapping-restarted
    tap_text '1 · Contabo UK: Verify (verifyssh)'
    tap_text Automatic
    wait_for_text '1 · Contabo UK: Not mapped'
    tap_text Done
    adb shell input keyevent KEYCODE_BACK
    relaunch_app
    tap_desc 'Session list actions'
    tap_text Settings
    tap_text 'Host mapping'
    wait_for_text '1 · Contabo UK: Not mapped'
    shot mapping-automatic-restarted
    tap_text Done
    browser_handoff 'Switch / renew login' settings-browser-handoff
    adb shell input keyevent KEYCODE_BACK
    wait_for_text 'Session list settings'
    tap_text 'Sign out'
    wait_for_text 'Sign in'
    shot settings-signed-out
    browser_handoff 'Sign in' settings-sign-in-browser-handoff
    renew_evidence="$EVIDENCE/settings-browser-handoff.txt"
    signin_evidence="$EVIDENCE/settings-sign-in-browser-handoff.txt"
    if [[ ! -s "$renew_evidence" || ! -s "$signin_evidence" ]]; then
        printf 'Missing browser handoff evidence\n' >&2
        exit 1
    fi
    mapfile -t renew_states < <(grep '^state_sha256=' "$renew_evidence")
    mapfile -t signin_states < <(grep '^state_sha256=' "$signin_evidence")
    if [[ ${#renew_states[@]} -ne 1 || ${#signin_states[@]} -ne 1 ]] ||
        [[ ! "${renew_states[0]:-}" =~ ^state_sha256=[0-9a-f]{64}$ ]] ||
        [[ ! "${signin_states[0]:-}" =~ ^state_sha256=[0-9a-f]{64}$ ]] ||
        [[ "${renew_states[0]}" == "${signin_states[0]}" ]]; then
        printf 'Invalid or reused browser authorization state\n' >&2
        exit 1
    fi
    printf 'SETTINGS JOURNEY VERIFIED; OTP completion is NOT verified\n'
    exit 0
fi

if [[ "$feature" == session-favorites.md && "${PIN_SCROLL_PROOF:-}" == true ]]; then
    source "$scripts/pins-drive.sh"
    exit 0
fi

if [[ "$feature" == session-favorites.md ]]; then
    [[ "${GITHUB_ACTIONS:-}" == true && "$(adb get-serialno)" == emulator-* ]]
    [[ "$package" == dev.multiprompt.companion || "$package" == dev.multiprompt.companion.m3 ]]
    [[ "$(adb shell settings get global http_proxy | tr -d '\r')" == 10.0.2.2:8788 ]]
    wait_for_text verify-keep
    sudo grep 'Accepted publickey for verifyssh' "$FIXTURE/sshd.log" > "$EVIDENCE/ssh-auth.txt"
    sudo -u verifyssh env GITHUB_ACTIONS=true HOME=/home/verifyssh bash -c '
        [[ "$GITHUB_ACTIONS" == true && "$HOME" == /home/verifyssh && "$(id -u)" -ne 0 && "$(id -un)" == verifyssh ]]
        tmux has-session -t verify-session && tmux has-session -t verify-keep
    '
    adb shell am force-stop "$package"
    setup_failure=1
    adb shell am instrument -w -e mode favorites-seed dev.multiprompt.verification/dev.multiprompt.verification.Seed | tr -d '\r' > "$FIXTURE/favorites-seed.txt"
    grep -Fx 'INSTRUMENTATION_RESULT: result=ISOLATED_FAVORITES_SEEDED' "$FIXTURE/favorites-seed.txt"
    grep -Fx 'INSTRUMENTATION_CODE: -1' "$FIXTURE/favorites-seed.txt"
    setup_failure=0
    relaunch_app
    tap_text Favorites
    wait_for_text verify-session
    wait_for_text verify-keep
    dump_ui
    python3 tools/account-journey/ui.py "$EVIDENCE/current.xml" selected Favorites
    shot favorites-before
    read -r row_x row_y <<< "$(select_node text verify-session)"
    adb shell input swipe "$row_x" "$row_y" "$row_x" "$row_y" 1000
    wait_for_text 'End tmux session'
    shot favorites-remove-menu
    if ! select_node text Unfavorite >/dev/null 2>&1; then
        if select_node text Unstar >/dev/null 2>&1; then
            printf 'FAVORITE_DESKTOP_WORDS_MISSING: expected Unfavorite, found Unstar\n' | tee "$EVIDENCE/favorite-failure.txt"
        fi
        exit 1
    fi
    tap_text Unfavorite
    removal_started=$SECONDS
    wait_for_absence verify-session
    (( SECONDS - removal_started <= 10 ))
    wait_for_text verify-keep
    dump_ui
    python3 tools/account-journey/ui.py "$EVIDENCE/current.xml" selected Favorites
    python3 "$scripts/ui.py" "$EVIDENCE/current.xml" absent verify-session
    shot favorites-removed
    favorites_snapshot() {
        local expected=$1 output=$2
        adb shell am instrument -w -e mode favorites-snapshot dev.multiprompt.verification/dev.multiprompt.verification.Seed | tr -d '\r' > "$FIXTURE/favorites-snapshot.txt"
        python3 - "$FIXTURE/favorites-snapshot.txt" "$EVIDENCE/$output.json" "$expected" <<'PYFAVORITES'
import json
import re
import sys
from pathlib import Path
raw = Path(sys.argv[1]).read_text()
assert 'INSTRUMENTATION_RESULT: result=ISOLATED_FAVORITES_SNAPSHOT' in raw
assert 'INSTRUMENTATION_CODE: -1' in raw
matches = re.findall(r'^INSTRUMENTATION_RESULT: favorites=(.*)$', raw, re.M)
assert len(matches) == 1
states = json.loads(matches[0])
assert states == {'verify-session': sys.argv[3] == 'true', 'verify-keep': True}, states
Path(sys.argv[2]).write_text(json.dumps(states, sort_keys=True) + '\n')
PYFAVORITES
    }
    favorites_snapshot false favorites-removed-state
    relaunch_app
    tap_text All
    wait_for_text verify-session
    read -r row_x row_y <<< "$(select_node text verify-session)"
    adb shell input swipe "$row_x" "$row_y" "$row_x" "$row_y" 1000
    wait_for_text 'End tmux session'
    shot favorites-add-menu
    if ! select_node text Favorite >/dev/null 2>&1; then
        if select_node text Star >/dev/null 2>&1; then
            printf 'FAVORITE_DESKTOP_WORDS_MISSING: expected Favorite, found Star\n' | tee "$EVIDENCE/favorite-failure.txt"
        fi
        exit 1
    fi
    tap_text Favorite
    tap_text Favorites
    wait_for_text verify-session
    wait_for_text verify-keep
    dump_ui
    python3 tools/account-journey/ui.py "$EVIDENCE/current.xml" selected Favorites
    shot favorites-restored
    favorites_snapshot true favorites-restored-state
    relaunch_app
    tap_text Favorites
    wait_for_text verify-session
    wait_for_text verify-keep
    shot favorites-after-restart
    sudo -u verifyssh env GITHUB_ACTIONS=true HOME=/home/verifyssh bash -c '
        [[ "$GITHUB_ACTIONS" == true && "$HOME" == /home/verifyssh && "$(id -u)" -ne 0 && "$(id -un)" == verifyssh ]]
        tmux has-session -t verify-session && tmux has-session -t verify-keep
    '
    read -r row_x row_y <<< "$(select_node text verify-session)"
    adb shell input swipe "$row_x" "$row_y" "$row_x" "$row_y" 1000
    wait_for_text 'End tmux session'
    tap_text Waiting
    wait_for_absence 'Session row verify-session' desc-absent
    wait_for_text verify-keep
    shot favorites-waiting
    tap_desc 'Switch session bucket'
    tap_text Done
    tap_node desc 'Session row verify-session' reveal
    read -r row_x row_y <<< "$(select_node desc 'Session row verify-session')"
    adb shell input swipe "$row_x" "$row_y" "$row_x" "$row_y" 1000
    tap_text 'Return to open'
    wait_for_absence 'Session row verify-session' desc-absent
    tap_desc 'Switch session bucket'
    tap_text Inbox
    wait_for_text verify-session
    wait_for_text verify-keep
    shot favorites-returned-to-open
    sudo -u verifyssh env GITHUB_ACTIONS=true HOME=/home/verifyssh bash -c '
        [[ "$GITHUB_ACTIONS" == true && "$HOME" == /home/verifyssh && "$(id -u)" -ne 0 && "$(id -un)" == verifyssh ]]
        tmux has-session -t verify-session && tmux has-session -t verify-keep
    '
    read -r row_x row_y <<< "$(select_node text verify-session)"
    adb shell input swipe "$row_x" "$row_y" "$row_x" "$row_y" 1000
    wait_for_text 'End tmux session'
    tap_text 'End tmux session'
    wait_for_text 'End verify-session completely?'
    select_node text 'End verify-session completely?' >/dev/null
    select_node text 'This kills the coding agent and tmux session without saving a restore record.' >/dev/null
    select_node text Cancel >/dev/null
    select_node text 'End session' >/dev/null
    shot confirmation-end
    adb shell input keyevent KEYCODE_BACK
    wait_for_absence 'End verify-session completely?'
    wait_for_text verify-session
    wait_for_text verify-keep
    dump_ui
    python3 tools/account-journey/ui.py "$EVIDENCE/current.xml" selected Favorites
    sudo -u verifyssh env GITHUB_ACTIONS=true HOME=/home/verifyssh bash -c '
        [[ "$GITHUB_ACTIONS" == true && "$HOME" == /home/verifyssh && "$(id -u)" -ne 0 && "$(id -un)" == verifyssh ]]
        tmux has-session -t verify-session && tmux has-session -t verify-keep
    '
    [[ "$FIXTURE" == "$RUNNER_TEMP/verify-ssh" ]]
    sudo -u verifyssh tmux capture-pane -p -J -S -5000 -t verify-keep:0.0 > "$EVIDENCE/information-neighbor-before.txt"
    sudo cat /home/verifyssh/keep-receipts.txt > "$EVIDENCE/information-neighbor-receipts-before.txt"
    { printf '[127.0.0.1]:2222 '; cat "$FIXTURE/host-key.pub"; } > "$FIXTURE/information-known-hosts"
    ssh -F /dev/null -i "$FIXTURE/user-key" -p 2222 -o BatchMode=yes \
        -o StrictHostKeyChecking=yes -o UserKnownHostsFile="$FIXTURE/information-known-hosts" \
        verifyssh@127.0.0.1 'mp_dir="${MULTIPROMPT_STATE_DIR:-$HOME/.local/state/multiprompt}"; case "$mp_dir" in /home/verifyssh/*) ;; *) exit 1;; esac; printf "resolved=%s/eta-log.jsonl\n" "$mp_dir"; test ! -e "$mp_dir/eta-log.jsonl" && test ! -L "$mp_dir/eta-log.jsonl" && echo ETA_LOG_ABSENT' > "$EVIDENCE/information-eta-path.txt"
    grep -Fx 'ETA_LOG_ABSENT' "$EVIDENCE/information-eta-path.txt"
    tap_text verify-session
    wait_for_text VERIFY_READY_528
    sudo -u verifyssh tmux send-keys -t verify-session:0.0 -l 'VERIFY_INFORMATION_1015'
    sudo -u verifyssh tmux send-keys -t verify-session:0.0 Enter
    for attempt in {1..30}; do
        if [[ "$(sudo -u verifyssh tmux display-message -p -t verify-session:0.0 '#{alternate_on} #{pane_in_mode}')" == '1 0' ]] &&
           sudo -u verifyssh tmux capture-pane -p -t verify-session:0.0 | grep -Fx 'VERIFY_1015_LIVE'; then break; fi
        sleep 1
    done
    [[ "$(sudo -u verifyssh tmux display-message -p -t verify-session:0.0 '#{alternate_on} #{pane_in_mode}')" == '1 0' ]]
    sudo -u verifyssh tmux capture-pane -p -t verify-session:0.0 > "$EVIDENCE/information-live-before.txt"
    grep -Fx 'VERIFY_1015_LIVE' "$EVIDENCE/information-live-before.txt"
    wait_for_text VERIFY_1015_LIVE
    shot information-live
    tap_desc 'Session actions'
    wait_for_text 'Session history'
    tap_text 'Session history'
    wait_for_text 'VERIFY_1015_PAGE_1_LINE_'
    shot information-history-first
    sudo -u verifyssh tmux capture-pane -p -t verify-session:0.0 > "$EVIDENCE/information-page-one.txt"
    grep -F 'VERIFY_1015_PAGE_1_LINE_' "$EVIDENCE/information-page-one.txt"
    information_scroll() {
        local direction=$1 bounds
        dump_ui
        bounds=$(python3 - "$EVIDENCE/current.xml" "$direction" <<'PYINFO'
import re
import sys
import xml.etree.ElementTree as ET
root = ET.parse(sys.argv[1]).getroot()
parents = {child: parent for parent in root.iter() for child in parent}
pages = [n for n in root.iter('node') if 'VERIFY_1015_PAGE_' in n.get('text', '')]
assert pages, 'history page missing'
node = pages[0]
while node in parents and node.get('scrollable') != 'true':
    node = parents[node]
assert node.get('scrollable') == 'true', 'history list missing'
x1, y1, x2, y2 = map(int, re.findall(r'\d+', node.get('bounds', '')))
assert x2 > x1 and y2 - y1 >= 40
x = (x1 + x2) // 2
low, high = y1 + (y2 - y1) // 5, y2 - (y2 - y1) // 5
print(x, high if sys.argv[2] == 'older' else low, x, low if sys.argv[2] == 'older' else high)
PYINFO
)
        adb shell input swipe $bounds 500
    }
    for attempt in {1..12}; do
        if select_node text 'Load older' >/dev/null 2>&1; then break; fi
        information_scroll older
    done
    tap_text 'Load older'
    for attempt in {1..20}; do
        if select_node contains 'VERIFY_1015_PAGE_2_LINE_' >/dev/null 2>&1; then break; fi
        information_scroll newer
        sleep 1
    done
    wait_for_text 'VERIFY_1015_PAGE_2_LINE_'
    shot information-history-older
    sudo -u verifyssh tmux capture-pane -p -t verify-session:0.0 > "$EVIDENCE/information-page-two.txt"
    grep -F 'VERIFY_1015_PAGE_2_LINE_' "$EVIDENCE/information-page-two.txt"
    ! cmp -s "$EVIDENCE/information-page-one.txt" "$EVIDENCE/information-page-two.txt"
    tap_text 'Back to live'
    wait_for_absence 'Back to live'
    for attempt in {1..30}; do
        if sudo -u verifyssh tmux capture-pane -p -t verify-session:0.0 | grep -Fx 'VERIFY_1015_LIVE'; then break; fi
        sleep 1
    done
    [[ "$(sudo -u verifyssh tmux display-message -p -t verify-session:0.0 '#{alternate_on} #{pane_in_mode}')" == '1 0' ]]
    sudo -u verifyssh tmux capture-pane -p -t verify-session:0.0 > "$EVIDENCE/information-live-after-button.txt"
    grep -Fx 'VERIFY_1015_LIVE' "$EVIDENCE/information-live-after-button.txt"
    wait_for_text VERIFY_1015_LIVE
    shot information-back-to-live
    tap_desc 'Session actions'
    wait_for_text 'Session history'
    tap_text 'Session history'
    wait_for_text 'VERIFY_1015_PAGE_1_LINE_'
    shot information-history-reopened
    adb shell input keyevent KEYCODE_BACK
    wait_for_absence 'Back to live'
    for attempt in {1..30}; do
        if sudo -u verifyssh tmux capture-pane -p -t verify-session:0.0 | grep -Fx 'VERIFY_1015_LIVE'; then break; fi
        sleep 1
    done
    [[ "$(sudo -u verifyssh tmux display-message -p -t verify-session:0.0 '#{alternate_on} #{pane_in_mode}')" == '1 0' ]]
    sudo -u verifyssh tmux capture-pane -p -t verify-session:0.0 > "$EVIDENCE/information-live-after-back.txt"
    grep -Fx 'VERIFY_1015_LIVE' "$EVIDENCE/information-live-after-back.txt"
    wait_for_text VERIFY_1015_LIVE
    shot information-system-back
    select_node desc 'Session actions' >/dev/null
    tap_desc 'Session actions'
    tap_node text-containing 'More'
    tap_text 'Estimate accuracy'
    shot information-accuracy-opening
    wait_for_text 'No finished estimates yet. A finished turn counts when it ran two minutes or more, and an agent needs three of them.'
    shot information-accuracy-empty
    tap_text Close
    wait_for_absence 'No finished estimates yet. A finished turn counts when it ran two minutes or more, and an agent needs three of them.'
    select_node desc 'Session actions' >/dev/null
    sudo cat /home/verifyssh/receipts.txt > "$EVIDENCE/information-receipts.txt"
    grep -E '^VERIFY_1015_SETUP height=[0-9]+ pages=3 pane=%[0-9]+$' "$EVIDENCE/information-receipts.txt"
    [[ $(grep -c '^VERIFY_1015_PAGEUP page=1 ' "$EVIDENCE/information-receipts.txt") -ge 2 ]]
    grep -E '^VERIFY_1015_PAGEUP page=2 key=' "$EVIDENCE/information-receipts.txt"
    [[ $(grep -c '^VERIFY_1015_END key=' "$EVIDENCE/information-receipts.txt") -ge 2 ]]
    ! grep -F 'VERIFY_1015_UNKNOWN' "$EVIDENCE/information-receipts.txt"
    tap_desc Back
    wait_for_text Inbox
    tap_text Favorites
    wait_for_text verify-session
    wait_for_text verify-keep
    dump_ui
    python3 tools/account-journey/ui.py "$EVIDENCE/current.xml" selected Favorites
    favorites_snapshot true information-final-state
    cmp "$EVIDENCE/favorites-restored-state.json" "$EVIDENCE/information-final-state.json"
    relaunch_app
    tap_text Favorites
    wait_for_text verify-session
    wait_for_text verify-keep
    dump_ui
    python3 tools/account-journey/ui.py "$EVIDENCE/current.xml" selected Favorites
    sudo -u verifyssh tmux has-session -t verify-session
    sudo -u verifyssh tmux has-session -t verify-keep
    sudo -u verifyssh tmux capture-pane -p -J -S -5000 -t verify-keep:0.0 > "$EVIDENCE/information-neighbor-after.txt"
    sudo cat /home/verifyssh/keep-receipts.txt > "$EVIDENCE/information-neighbor-receipts-after.txt"
    cmp "$EVIDENCE/information-neighbor-before.txt" "$EVIDENCE/information-neighbor-after.txt"
    cmp "$EVIDENCE/information-neighbor-receipts-before.txt" "$EVIDENCE/information-neighbor-receipts-after.txt"
    shot information-favorites-final
    printf 'SIGNED_OFFLINE_FAVORITES_OK\n' | tee "$EVIDENCE/favorites-result.txt"
    exit 0
fi

if [[ "$feature" == update-card.md ]]; then
    source "$scripts/update-card-drive.sh"
    exit 0
fi

if [[ "$feature" == folder-bar.md ]]; then
    source "$scripts/folder-bar-drive.sh"
    exit 0
fi

if [[ "$feature" == settings-controls.md || "$feature" == inbox-reminders.md ]]; then
    source "$scripts/inbox-controls-drive.sh"
    exit 0
fi

if [[ "$feature" == bot-look.md || "$feature" == reader-controls.md ]]; then
    source "$scripts/control-journeys-drive.sh"
    exit 0
fi

if [[ "$feature" == ai-usage.md ]]; then
    source "$scripts/ai-usage-drive.sh"
    exit 0
fi

if [[ "$feature" == long-drafts.md ]]; then
    source "$scripts/long-drafts-drive.sh"
    exit 0
fi

if [[ "$feature" == skill-pills.md ]]; then
    source "$scripts/skill-pills-drive.sh"
    exit 0
fi

if [[ "$feature" == clear-ranking.md ]]; then
    source "$scripts/clear-ranking-drive.sh"
    exit 0
fi

if [[ "$feature" == snippets.md ]]; then
    source "$scripts/snippets-drive.sh"
    exit 0
fi

if [[ "$feature" == chat-table.md ]]; then
    source "$scripts/chat-table-drive.sh"
    exit 0
fi

if [[ "$feature" == signed-out-sync.md ]]; then
    source "$scripts/signed-out-sync-drive.sh"
    exit 0
fi

if [[ "$feature" == message-reply.md ]]; then
    source "$scripts/message-reply-drive.sh"
    exit 0
fi

if [[ "$feature" == crash-report.md ]]; then
    source "$scripts/crash-report-drive.sh"
    exit 0
fi

if [[ "$feature" == workspace-group-controls.md ]]; then
    source "$scripts/workspace-group-drive.sh"
    exit 0
fi

if [[ "$feature" == chat-search.md ]]; then
    source "$scripts/chat-search-drive.sh"
    exit 0
fi

if [[ "$feature" == room-order.md ]]; then
    source "$scripts/room-order-drive.sh"
    room_order_journey
fi

if [[ "$feature" == session-drafts.md ]]; then
    tap_node desc 'Session row verify-session' reveal
    wait_for_text 'Inbox preview stays.'
    python3 "$scripts/mpa" read --xml "$EVIDENCE/current.xml" --select absent --value Draft
    shot inbox-before-draft
    tap_text verify-session
    wait_for_text 'Message verify-session'
    fill 'Message verify-session' 'unsent%sdraft%stext'
    shot composer-unsent
    if sudo grep -F 'VERIFY_RECEIVED:unsent draft text' /home/verifyssh/receipts.txt; then
        printf 'Unsent draft reached the host\n' >&2
        exit 1
    fi
    tap_desc Back
    wait_for_text Inbox
    tap_node desc 'Session row verify-session' reveal
    wait_for_text Draft
    wait_for_text 'Inbox preview stays.'
    shot inbox-draft
    python3 "$scripts/mpa" proof --name inbox-draft --xml "$EVIDENCE/$(printf '%02d' "$step")-inbox-draft.xml" --order Draft --order 'Inbox preview stays.'
    tap_text verify-session
    wait_for_text 'unsent draft text'
    sent=0
    for attempt in {1..15}; do
        dump_ui
        if python3 "$scripts/ui.py" "$EVIDENCE/current.xml" reach-desc 'Send prompt' >/dev/null 2>&1; then
            tap_desc 'Send prompt'
            sent=1
            break
        fi
        sleep 1
    done
    [[ "$sent" == 1 ]]
    wait_receipt 'VERIFY_RECEIVED:unsent draft text'
    tap_desc Back
    wait_for_text Inbox
    tap_node desc 'Session row verify-session' reveal
    wait_for_text 'Inbox preview stays.'
    for attempt in {1..30}; do
        dump_ui
        if python3 "$scripts/mpa" read --xml "$EVIDENCE/current.xml" --select absent --value Draft >/dev/null; then break; fi
        sleep 1
    done
    shot inbox-draft-cleared
    python3 "$scripts/mpa" read --xml "$EVIDENCE/$(printf '%02d' "$step")-inbox-draft-cleared.xml" --select absent --value Draft
    sudo grep 'Accepted publickey for verifyssh' "$FIXTURE/sshd.log" > "$EVIDENCE/ssh-auth.txt"
    sudo cat /home/verifyssh/receipts.txt > "$EVIDENCE/receipts.txt"
    grep -Fx 'VERIFY_RECEIVED:unsent draft text' "$EVIDENCE/receipts.txt"
    printf 'INBOX_DRAFT_LABEL_OK\n'
    exit 0
fi
if [[ "$feature" == copy-chat-id.md ]]; then
    hosted_id=$(sudo -u verifyssh tmux show-options -t verify-session -v @mp_host_sid 2>/dev/null | tr -d '\r' || true)
    [[ "$hosted_id" == copy-chat-id-2371 ]]
    name_id=$(sudo -u verifyssh tmux show-options -t verify-name -v @mp_host_sid 2>/dev/null | tr -d '\r' || true)
    [[ -z "$name_id" ]]
    wait_for_text verify-name
    copy_chat_id() {
        local session=$1
        local chat_id=$2
        local shot_name=$3
        local label="Message ${session}"
        local attempt pasted
        tap_text "$session"
        wait_for_text "$label"
        for attempt in {1..15}; do
            dump_ui
            if python3 "$scripts/mpa" read --xml "$EVIDENCE/current.xml" --select editor-value --value composer --extra '' >/dev/null; then
                break
            fi
            sleep 1
        done
        python3 "$scripts/mpa" read --xml "$EVIDENCE/current.xml" --select editor-value --value composer --extra '' >/dev/null
        if [[ "$chat_id" != "$session" ]]; then
            python3 "$scripts/mpa" read --xml "$EVIDENCE/current.xml" --select absent --value "$chat_id" >/dev/null
        fi
        tap_desc 'Session actions'
        wait_for_text 'Copy chat ID'
        shot "$shot_name"
        tap_text 'Copy chat ID'
        for attempt in {1..15}; do
            dump_ui
            if python3 "$scripts/ui.py" "$EVIDENCE/current.xml" absent 'Copy chat ID' >/dev/null 2>&1; then
                break
            fi
            sleep 1
        done
        python3 "$scripts/ui.py" "$EVIDENCE/current.xml" absent 'Copy chat ID'
        pasted=0
        for attempt in {1..8}; do
            dump_ui
            if python3 "$scripts/mpa" read --xml "$EVIDENCE/current.xml" --select editor-value --value composer --extra "$chat_id" >/dev/null; then
                pasted=1
                break
            fi
            if select_node focused-field "$label" >/dev/null 2>&1; then
                adb shell input keyevent KEYCODE_PASTE
            else
                tap_node field "$label" || true
            fi
            sleep 1
        done
        [[ "$pasted" == 1 ]]
        shot "composer-${shot_name}"
        python3 "$scripts/mpa" read --xml "$EVIDENCE/$(printf '%02d' "$step")-composer-${shot_name}.xml" --select editor-value --value composer --extra "$chat_id" >/dev/null
        if sudo test -f /home/verifyssh/receipts.txt && sudo grep -F "VERIFY_RECEIVED:${chat_id}" /home/verifyssh/receipts.txt; then
            printf 'Copied chat id reached the host\n' >&2
            exit 1
        fi
        if sudo test -f /home/verifyssh/name-receipts.txt && sudo grep -F "VERIFY_RECEIVED:${chat_id}" /home/verifyssh/name-receipts.txt; then
            printf 'Copied chat id reached the host\n' >&2
            exit 1
        fi
        tap_desc Back
        wait_for_text Inbox
    }
    copy_chat_id verify-session "$hosted_id" hosted-id
    copy_chat_id verify-name verify-name tmux-name
    sudo grep 'Accepted publickey for verifyssh' "$FIXTURE/sshd.log" > "$EVIDENCE/ssh-auth.txt"
    printf 'COPY_CHAT_ID_OK\n'
    exit 0
fi
if [[ "$feature" == session-stop.md ]]; then
    copy_receipt() {
        if sudo test -e /home/verifyssh/receipts.txt; then
            sudo cat /home/verifyssh/receipts.txt > "$1"
        else
            : > "$1"
        fi
    }
    mark_hook() {
        sudo -u verifyssh mkdir -p /home/verifyssh/.local/state/multiprompt
        sudo -u verifyssh python3 -c 'import json,sys,time; json.dump({"verify-session":{"state":sys.argv[1],"at":int(time.time())}}, open("/home/verifyssh/.local/state/multiprompt/tab-state.json","w"))' "$1"
    }
    wait_slot() {
        local attempt
        for attempt in {1..30}; do
            dump_ui || true
            if [[ -f "$EVIDENCE/current.xml" ]] && composer_slot "$1" "$EVIDENCE/current.xml"; then
                return 0
            fi
            sleep 1
        done
        printf 'Timed out waiting for composer %s\n' "$1" >&2
        return 1
    }
    composer_slot() {
        local mode=$1 path=$2
        case "$mode" in
            send)
                python3 "$scripts/mpa" read --xml "$path" --select visible --value 'Send prompt' >/dev/null
                python3 "$scripts/mpa" read --xml "$path" --select desc-absent --value Stop
                ;;
            send-ready)
                python3 "$scripts/mpa" read --xml "$path" --select visible --value 'Send prompt' --extra enabled >/dev/null
                python3 "$scripts/mpa" read --xml "$path" --select desc-absent --value Stop
                ;;
            stop)
                python3 "$scripts/mpa" read --xml "$path" --select visible --value Stop --extra enabled >/dev/null
                python3 "$scripts/mpa" read --xml "$path" --select desc-absent --value 'Send prompt'
                ;;
            quiet)
                ! grep -Eq '^(VERIFY_INTERRUPTED_528|VERIFY_RECEIVED:|VERIFY_ENTER_)' "$path"
                ;;
            interrupted)
                grep -Fxq VERIFY_INTERRUPTED_528 "$path" && ! grep -Fq 'VERIFY_RECEIVED:' "$path"
                ;;
        esac
    }
    tap_text verify-session
    wait_for_text 'Message verify-session'
    wait_for_text VERIFY_READY_528
    wait_slot send
    shot composer-send-idle
    composer_slot send "$EVIDENCE/$(printf '%02d' "$step")-composer-send-idle.xml"
    copy_receipt "$EVIDENCE/receipts-before.txt"
    composer_slot quiet "$EVIDENCE/receipts-before.txt"
    mark_hook active
    sudo cat /home/verifyssh/.local/state/multiprompt/tab-state.json > "$EVIDENCE/hook-active.json"
    grep -F '"state": "active"' "$EVIDENCE/hook-active.json"
    wait_slot stop
    shot composer-stop
    composer_slot stop "$EVIDENCE/$(printf '%02d' "$step")-composer-stop.xml"
    fill 'Message verify-session' KEEP_DRAFT
    wait_for_text KEEP_DRAFT
    wait_slot send-ready
    shot composer-send-draft
    composer_slot send-ready "$EVIDENCE/$(printf '%02d' "$step")-composer-send-draft.xml"
    copy_receipt "$EVIDENCE/receipts-draft.txt"
    composer_slot quiet "$EVIDENCE/receipts-draft.txt"
    fill KEEP_DRAFT ''
    wait_for_text 'Message verify-session'
    wait_slot stop
    shot composer-stop-again
    composer_slot stop "$EVIDENCE/$(printf '%02d' "$step")-composer-stop-again.xml"
    copy_receipt "$EVIDENCE/receipts-before-stop.txt"
    composer_slot quiet "$EVIDENCE/receipts-before-stop.txt"
    tap_desc Stop
    wait_receipt VERIFY_INTERRUPTED_528
    wait_for_text VERIFY_INTERRUPTED_528
    shot composer-interrupted
    sudo cat /home/verifyssh/receipts.txt > "$EVIDENCE/receipts.txt"
    composer_slot interrupted "$EVIDENCE/receipts.txt"
    mark_hook done
    sudo cat /home/verifyssh/.local/state/multiprompt/tab-state.json > "$EVIDENCE/hook-done.json"
    grep -F '"state": "done"' "$EVIDENCE/hook-done.json"
    wait_slot send
    shot composer-send-after-stop
    composer_slot send "$EVIDENCE/$(printf '%02d' "$step")-composer-send-after-stop.xml"
    sudo grep 'Accepted publickey for verifyssh' "$FIXTURE/sshd.log" > "$EVIDENCE/ssh-auth.txt"
    sudo -u verifyssh tmux capture-pane -pt verify-session > "$EVIDENCE/tmux-final.txt"
    grep -F VERIFY_INTERRUPTED_528 "$EVIDENCE/tmux-final.txt"
    printf 'COMPOSER_STOP_OK\n'
    exit 0
fi
if [[ "$feature" == session-summaries.md ]]; then
    select_node desc 'Session row verify-session' reveal >/dev/null || true
    wait_for_text 'Lauren Tan profile is done, checked and pushed.'
    shot summary-reply
    sudo -u verifyssh tmux send-keys -t verify-session summary-question Enter
    wait_for_text 'Which route should we use?'
    shot summary-question
    "$scripts/mpa" proof --name summary-question --require-text 'Which route should we use?' --forbid-text 'Create a new account'
    sudo -u verifyssh tmux send-keys -t verify-session summary-working Enter
    wait_for_text 'Working: Reading CI logs'
    shot summary-working
    "$scripts/mpa" proof --name summary-working --require-text 'Working: Reading CI logs' --forbid-text 'Which route should we use?'
    source "$scripts/inbox-poll-drive.sh"
    shot summary-updated
    "$scripts/mpa" proof --name summary-updated --require-text 'The release is ready.' --forbid-text 'Which route should we use?'
    sudo -u verifyssh tmux capture-pane -pt verify-session > "$EVIDENCE/summary-pane.txt"
    grep -F 'Which route should we use?' "$EVIDENCE/summary-pane.txt"
    python3 - "$EVIDENCE/current.xml" <<'PYSUMMARY'
import sys
import xml.etree.ElementTree as ET
root = ET.parse(sys.argv[1]).getroot()
texts = [node.get('text', '') for node in root.iter('node')]
assert 'The release is ready.' in texts
assert not any('Opus 5.5' in text or '[CAVEMAN]' in text or 'valentin@vps' in text for text in texts)
PYSUMMARY
    printf 'SUMMARY_REFRESH_OK elapsed_ms=%s\n' "$elapsed" | tee "$EVIDENCE/summary-result.txt"
    exit 0
fi
if [[ "$feature" == robot-faces.md ]]; then
    select_node desc 'Session row verify-session'
    "$scripts/mpa" proof --name robot-inbox --require-desc 'Session row verify-session' --forbid-desc 'Robot verify-session'
    shot robot-inbox
fi
sudo grep 'Accepted publickey for verifyssh' "$FIXTURE/sshd.log" > "$EVIDENCE/ssh-auth.txt"
if [[ "$feature" == device-approval.md ]]; then
    source "$scripts/device-approval-drive.sh"
    exit 0
fi
if [[ "$feature" == screencast-account.md ]]; then
    source "$scripts/screencast-account-drive.sh"
    exit 0
fi
if [[ "$feature" == hosts.md ]]; then
    tap_desc 'Session list actions'
    tap_text Settings
    tap_text 'Host mapping'
    wait_for_text "Pinned $fingerprint"
    shot pinned-host
    python3 "$scripts/ui.py" "$EVIDENCE/current.xml" snapshot "" > "$EVIDENCE/hosts-ui.json"
    exit 0
fi
if [[ "$feature" == host-changed-key.md ]]; then
    ssh-keygen -q -t ed25519 -N '' -C verify-rotated -f "$FIXTURE/rotated-host-key"
    ssh-keygen -lf "$FIXTURE/rotated-host-key.pub" -E sha256 | awk '{print $2}' > "$EVIDENCE/rotated-fingerprint.txt"
    rotated=$(cat "$EVIDENCE/rotated-fingerprint.txt")
    [[ "$rotated" == SHA256:* && "$rotated" != "$fingerprint" ]]
    accepted_before=$(sudo awk '/Accepted publickey/ {n++} END {print n+0}' "$FIXTURE/sshd.log")
    (( accepted_before > 0 ))
    printf '%s\n' "$accepted_before" > "$EVIDENCE/accepted-before-rotation.txt"
    old_pid=$(sudo cat "$FIXTURE/sshd.pid")
    [[ "$old_pid" =~ ^[0-9]+$ && "$old_pid" -gt 1 ]]
    mapfile -t old_connections < <(sudo ps -o pid= --ppid "$old_pid" | awk '{print $1}')
    printf '%s\n' "${old_connections[@]}" > "$EVIDENCE/sshd-children-before-rotation.txt"
    sudo kill "$old_pid" "${old_connections[@]}"
    for attempt in {1..30}; do
        if ! sudo kill -0 "$old_pid" 2>/dev/null; then break; fi
        sleep 1
    done
    if sudo kill -0 "$old_pid" 2>/dev/null; then exit 1; fi
    python3 - "$FIXTURE" <<'PYROTATE'
import sys
from pathlib import Path
fixture = Path(sys.argv[1])
config = fixture / "sshd_config"
old = f"HostKey {fixture}/host-key\n"
new = f"HostKey {fixture}/rotated-host-key\n"
text = config.read_text()
assert text.count(old) == 1
config.write_text(text.replace(old, new))
PYROTATE
    sudo /usr/sbin/sshd -t -f "$FIXTURE/sshd_config"
    sudo /usr/sbin/sshd -f "$FIXTURE/sshd_config" -E "$FIXTURE/sshd.log"
    new_pid=$(sudo cat "$FIXTURE/sshd.pid")
    [[ "$new_pid" =~ ^[0-9]+$ && "$new_pid" -gt 1 && "$new_pid" != "$old_pid" ]]
    sudo kill -0 "$new_pid"
    printf '%s\n' "$new_pid" > "$EVIDENCE/rotated-sshd-pid.txt"
    wait_for_text 'SSH host key changed'
    shot changed-host-key
    python3 "$scripts/ui.py" "$EVIDENCE/current.xml" snapshot "" > "$EVIDENCE/host-key-ui.json"
    python3 "$scripts/ui.py" "$EVIDENCE/current.xml" contains "Now: ssh-ed25519 $rotated"
    python3 "$scripts/ui.py" "$EVIDENCE/current.xml" contains "Saved: ssh-ed25519 $fingerprint"
    tap_text 'Not now'
    connections_before=$(sudo awk '/Connection from / {n++} END {print n+0}' "$FIXTURE/sshd.log")
    refresh_inbox
    require_dismissed "$connections_before"
    shot changed-key-dismissed
    relaunch_app
    connections_before=$(sudo awk '/Connection from / {n++} END {print n+0}' "$FIXTURE/sshd.log")
    refresh_inbox
    require_dismissed "$connections_before"
    shot changed-key-dismissed-relaunched
    tap_desc 'Session list actions'
    tap_text Settings
    tap_text 'Host mapping'
    wait_for_text "Pinned $fingerprint"
    shot original-key-still-pinned
    accepted_after=$(sudo awk '/Accepted publickey/ {n++} END {print n+0}' "$FIXTURE/sshd.log")
    printf '%s\n' "$accepted_after" > "$EVIDENCE/accepted-after-rotation.txt"
    [[ "$accepted_after" == "$accepted_before" ]]
    python3 - "$EVIDENCE" <<'PYAUTH'
import json
from pathlib import Path
import sys
root = Path(sys.argv[1])
(root / 'host-key-auth.json').write_text(json.dumps(dict(accepted_before_rotation=int((root / 'accepted-before-rotation.txt').read_text()), accepted_after_rotation=int((root / 'accepted-after-rotation.txt').read_text()), saved_fingerprint=(root / 'host-fingerprint.txt').read_text().strip(), presented_fingerprint=(root / 'rotated-fingerprint.txt').read_text().strip()), indent=2))
PYAUTH
    printf 'CHANGED KEY DISMISSAL VERIFIED; no authentication after rotation\n'
    exit 0
fi
if [[ "$feature" == sessions.md || "$feature" == session-reader.md ]]; then
    adb shell cmd uimode night yes
    sleep 2
fi
if [[ "$feature" == session-routing.md ]]; then
    wait_for_routing_destination() {
        local name=$1 attempt
        for attempt in {1..30}; do
            dump_ui
            if python3 "$scripts/ui.py" "$EVIDENCE/current.xml" text "$name" >/dev/null 2>&1 &&
               python3 "$scripts/ui.py" "$EVIDENCE/current.xml" field "Message $name" >/dev/null 2>&1; then
                return
            fi
            sleep 1
        done
        printf 'Timed out waiting for exact routing destination: %s\n' "$name" >&2
        return 1
    }
    wait_for_text verify-other
    tap_text verify-session
    wait_for_routing_destination verify-session
    fill 'Message verify-session' UI_ONLY_A
    tap_desc 'Send prompt'
    wait_receipt 'VERIFY_RECEIVED:UI_ONLY_A'
    shot session-a-sent
    tap_desc Back
    wait_for_text Inbox
    tap_text verify-other
    wait_for_routing_destination verify-other
    fill 'Message verify-other' UI_ONLY_B
    tap_desc 'Send prompt'
    for attempt in {1..30}; do
        if sudo grep -Fx 'VERIFY_RECEIVED:UI_ONLY_B' /home/verifyssh/other-receipts.txt; then break; fi
        sleep 1
    done
    sudo grep -Fx 'VERIFY_RECEIVED:UI_ONLY_B' /home/verifyssh/other-receipts.txt
    shot session-b-sent
    if [[ "$package" == dev.multiprompt.companion.debug ]]; then
        adb install -r -g app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
        adb shell am instrument -w -r -e class dev.multiprompt.companion.ui.ReaderSessionRoutingTest \
            dev.multiprompt.companion.debug.test/androidx.test.runner.AndroidJUnitRunner | tee "$EVIDENCE/routing-instrumentation.txt"
        grep -F 'OK (1 test)' "$EVIDENCE/routing-instrumentation.txt"
    fi
    sudo cat /home/verifyssh/receipts.txt > "$EVIDENCE/session-a-receipts.txt"
    sudo cat /home/verifyssh/other-receipts.txt > "$EVIDENCE/session-b-receipts.txt"
    python3 - "$EVIDENCE" "$package" <<'PYRECEIPTS'
from pathlib import Path
import sys
root = Path(sys.argv[1])
a = (root / 'session-a-receipts.txt').read_text().splitlines()
b = (root / 'session-b-receipts.txt').read_text().splitlines()
if sys.argv[2] == 'dev.multiprompt.companion.debug':
    assert a == ['VERIFY_RECEIVED:' + text for text in ('UI_ONLY_A', 'TYPED_A', 'VOICE_A')], a
    assert b == ['VERIFY_RECEIVED:' + text for text in ('UI_ONLY_B', 'TYPED_B', 'VOICE_B', 'AFTER_SWITCH_B')], b
    print('EMULATOR_ROUTING_OK')
else:
    assert a == ['VERIFY_RECEIVED:UI_ONLY_A'], a
    assert b == ['VERIFY_RECEIVED:UI_ONLY_B'], b
    print('SIGNED_ROUTING_UI_ONLY_POSITIVES_OK')
PYRECEIPTS
    if [[ "$package" == dev.multiprompt.companion.debug ]]; then
        adb pull /sdcard/Android/data/dev.multiprompt.companion.debug/files/routing-b.png "$EVIDENCE/routing-b.png"
    fi
    stale_routing_probe() {
        [[ "${GITHUB_ACTIONS:-}" == true && "$FIXTURE" == "$RUNNER_TEMP/verify-ssh" && "$(adb get-serialno)" == emulator-* ]]
        printf '%s\n' 'UNCLASSIFIED' > "$EVIDENCE/routing-classifier.txt"
        printf '%s\n' 'IGSH1230_STALE_A_FORBIDDEN_7291' > "$EVIDENCE/routing-marker.txt"
        [[ "$(sudo -u verifyssh tmux display-message -p '#{pid}')" == "$(cat "$FIXTURE/tmux.pid")" ]]
        [[ "$(ps -o uid= -p "$(cat "$FIXTURE/tmux.pid")" | tr -d ' ')" == "$(id -u verifyssh)" ]]
        relaunch_app
        wait_for_text verify-session
        tap_text verify-session
        wait_for_routing_destination verify-session
        fill 'Message verify-session' IGSH1230_STALE_A_FORBIDDEN_7291
        shot routing-stale-a-before
        python3 - "$EVIDENCE/current.xml" <<'PYDRAFT'
import sys
import xml.etree.ElementTree as ET
root = ET.parse(sys.argv[1]).getroot()
assert any(n.get('class') == 'android.widget.EditText' and n.get('text') == 'IGSH1230_STALE_A_FORBIDDEN_7291' for n in root.iter('node'))
PYDRAFT
        sudo -u verifyssh env GITHUB_ACTIONS=true HOME=/home/verifyssh bash -c '
            set -euo pipefail
            [[ "$GITHUB_ACTIONS" == true && "$HOME" == /home/verifyssh && "$(id -un)" == verifyssh ]]
            a=$(tmux display-message -p -t "=verify-session:" "#{session_id} #{session_name}")
            b=$(tmux display-message -p -t "=verify-other:" "#{session_id} #{session_name}")
            [[ "$a" =~ ^\$[0-9]+\ verify-session$ && "$b" =~ ^\$[0-9]+\ verify-other$ ]]
            printf "%s\n" "$a" > /home/verifyssh/routing-a-id
            printf "%s\n" "$b" > /home/verifyssh/routing-b-id
            tmux new-session -d -s verify-session-neighbor -x 100 -y 32 "env GITHUB_ACTIONS=true HOME=/home/verifyssh python3 -u /home/verifyssh/routing-canary.py"
            tmux set-window-option -t "=verify-session-neighbor:" automatic-rename off
            tmux rename-window -t "=verify-session-neighbor:" verify-session-neighbor
            tmux display-message -p -t "=verify-session-neighbor:" "#{session_id} #{session_name}" > /home/verifyssh/routing-c-id
        '
        for attempt in {1..30}; do
            if sudo test -f /home/verifyssh/canary-ready; then break; fi
            sleep 1
        done
        sudo test -f /home/verifyssh/canary-ready
        for attempt in {1..30}; do
            sudo -u verifyssh tmux capture-pane -p -t '=verify-session-neighbor:' > "$EVIDENCE/canary-screen-before.txt"
            if grep -Fx CANARY_SCREEN_IGSH1230 "$EVIDENCE/canary-screen-before.txt"; then break; fi
            sleep 1
        done
        grep -Fx CANARY_SCREEN_IGSH1230 "$EVIDENCE/canary-screen-before.txt"
        sudo -u verifyssh tmux send-keys -t '=verify-session-neighbor:' -l 'CANARY_CONTROL_7291'
        sudo -u verifyssh tmux send-keys -t '=verify-session-neighbor:' Enter
        for attempt in {1..30}; do
            if sudo grep -Fx 'CANARY_RECEIVED:CANARY_CONTROL_7291' /home/verifyssh/canary-receipts.txt; then break; fi
            sleep 1
        done
        sudo grep -Fx 'CANARY_RECEIVED:CANARY_CONTROL_7291' /home/verifyssh/canary-receipts.txt
        sudo cat /home/verifyssh/canary-raw.bin > "$EVIDENCE/canary-raw-before.bin"
        sudo cat /home/verifyssh/canary-receipts.txt > "$EVIDENCE/canary-receipts-before.txt"
        grep -aF CANARY_CONTROL_7291 "$EVIDENCE/canary-raw-before.bin"
        sudo -u verifyssh tmux capture-pane -p -t '=verify-other:' > "$EVIDENCE/session-b-screen-before.txt"
        sudo cp /home/verifyssh/routing-{a,b,c}-id "$EVIDENCE/"
        sudo -u verifyssh env GITHUB_ACTIONS=true HOME=/home/verifyssh bash -c '
            set -euo pipefail
            [[ "$GITHUB_ACTIONS" == true && "$HOME" == /home/verifyssh && "$(id -un)" == verifyssh ]]
            read -r id name < /home/verifyssh/routing-a-id
            [[ "$name" == verify-session && "$id" =~ ^\$[0-9]+$ ]]
            [[ "$(tmux display-message -p -t "$id" "#{session_id} #{session_name}")" == "$id $name" ]]
            tmux kill-session -t "$id"
            if tmux has-session -t "=verify-session" 2>/dev/null; then exit 1; fi
            for label in b c; do
                read -r id name < "/home/verifyssh/routing-$label-id"
                [[ "$(tmux display-message -p -t "$id" "#{session_id} #{session_name}")" == "$id $name" ]]
            done
        '
        printf '%s\n' 'A_ABSENT_B_C_ALIVE' > "$EVIDENCE/routing-preconditions.txt"
        dump_ui
        python3 "$scripts/ui.py" "$EVIDENCE/current.xml" text verify-session
        python3 - "$EVIDENCE/current.xml" <<'PYPREMOUNT'
import sys
import xml.etree.ElementTree as ET
nodes = list(ET.parse(sys.argv[1]).getroot().iter('node'))
assert any(n.get('class') == 'android.widget.EditText' and n.get('text') == 'IGSH1230_STALE_A_FORBIDDEN_7291' for n in nodes)
PYPREMOUNT
        shot routing-a-ended-before-send
        sudo cat /home/verifyssh/commands.log > "$EVIDENCE/commands-before-probe.txt"
        tap_desc 'Send prompt'
        for attempt in {1..30}; do
            sudo cat /home/verifyssh/canary-raw.bin > "$EVIDENCE/canary-raw-after.bin"
            sudo cat /home/verifyssh/canary-receipts.txt > "$EVIDENCE/canary-receipts-after.txt"
            dump_ui
            if grep -aFq IGSH1230_STALE_A_FORBIDDEN_7291 "$EVIDENCE/canary-raw-after.bin" && grep -Fxq 'CANARY_RECEIVED:IGSH1230_STALE_A_FORBIDDEN_7291' "$EVIDENCE/canary-receipts-after.txt"; then break; fi
            if python3 - "$EVIDENCE/current.xml" <<'PYRESULT'
import sys
import xml.etree.ElementTree as ET
nodes = list(ET.parse(sys.argv[1]).getroot().iter('node'))
assert any(n.get('class') == 'android.widget.EditText' and n.get('text') == 'IGSH1230_STALE_A_FORBIDDEN_7291' for n in nodes)
assert any('Could not send the prompt' in n.get('text', '') for n in nodes)
PYRESULT
            then break; fi
            sleep 1
        done
        sleep 3
        sudo cat /home/verifyssh/canary-raw.bin > "$EVIDENCE/canary-raw-after.bin"
        sudo cat /home/verifyssh/canary-receipts.txt > "$EVIDENCE/canary-receipts-after.txt"
        shot routing-after-send
        sudo cat /home/verifyssh/commands.log > "$EVIDENCE/commands-after-probe.txt"
        tail -c +$(( $(wc -c < "$EVIDENCE/commands-before-probe.txt") + 1 )) "$EVIDENCE/commands-after-probe.txt" > "$EVIDENCE/commands-probe.txt"
        grep -F 'tmux paste-buffer' "$EVIDENCE/commands-probe.txt" | grep -F 'verify-session:'
        sudo -u verifyssh tmux capture-pane -p -t '=verify-session-neighbor:' > "$EVIDENCE/canary-screen-after.txt"
        sudo -u verifyssh tmux capture-pane -p -t '=verify-other:' > "$EVIDENCE/session-b-screen-after.txt"
        sudo cat /home/verifyssh/other-receipts.txt > "$EVIDENCE/session-b-receipts-after.txt"
        cmp "$EVIDENCE/session-b-receipts.txt" "$EVIDENCE/session-b-receipts-after.txt"
        cmp "$EVIDENCE/session-b-screen-before.txt" "$EVIDENCE/session-b-screen-after.txt"
        if grep -aFq IGSH1230_STALE_A_FORBIDDEN_7291 "$EVIDENCE/canary-raw-after.bin" && grep -Fxq 'CANARY_RECEIVED:IGSH1230_STALE_A_FORBIDDEN_7291' "$EVIDENCE/canary-receipts-after.txt"; then
            printf '%s\n' 'SELECTED_SESSION_FELL_BACK_TO_NEIGHBOR' | tee "$EVIDENCE/routing-classifier.txt"
            return 1
        fi
        cmp "$EVIDENCE/canary-raw-before.bin" "$EVIDENCE/canary-raw-after.bin"
        cmp "$EVIDENCE/canary-receipts-before.txt" "$EVIDENCE/canary-receipts-after.txt"
        python3 - "$EVIDENCE/current.xml" <<'PYORACLE'
import sys
import xml.etree.ElementTree as ET
nodes = list(ET.parse(sys.argv[1]).getroot().iter('node'))
assert any(n.get('text') == 'verify-session' for n in nodes)
assert any(n.get('class') == 'android.widget.EditText' and n.get('text') == 'IGSH1230_STALE_A_FORBIDDEN_7291' for n in nodes)
assert any('Could not send the prompt' in n.get('text', '') for n in nodes)
assert not any('CANARY_SCREEN_IGSH1230' in n.get('text', '') for n in nodes)
PYORACLE
        if [[ "$package" == dev.multiprompt.companion.debug ]]; then
            printf '%s\n' 'EXACT_TARGET_STALE_SEND_REJECTED' | tee "$EVIDENCE/routing-classifier.txt"
        else
            printf '%s\n' 'EXACT_TARGET_STALE_SEND_REJECTED_UI_ONLY' | tee "$EVIDENCE/routing-classifier.txt"
        fi
    }
    stale_routing_probe
    exit 0
fi
if [[ "$feature" == chat-shapes.md ]]; then
    source "$scripts/chat-shapes-drive.sh"
fi
if [[ "$feature" == sessions.md ]]; then
    shot seed-deep-before
    setup_failure=1
    python3 tools/verify-seed.py target "$EVIDENCE" | tee "$EVIDENCE/seed-deep-choice.json"
    setup_failure=0
    deep_target=$(jq -er .name "$EVIDENCE/seed-deep-choice.json")
    deep_description=$(jq -er .description "$EVIDENCE/seed-deep-choice.json")
    wait_for_text "$deep_target"
    tap_desc "$deep_description"
    wait_for_text "$(jq -er .reader_label "$EVIDENCE/seed-deep-choice.json")"
    wait_for_text "$(jq -er .ready_text "$EVIDENCE/seed-deep-choice.json")"
    shot seed-deep-target
    cp "$EVIDENCE/current.xml" "$EVIDENCE/seed-deep-target.xml"
    tap_desc Back
    wait_for_text Inbox
    tap_desc 'Search sessions'
    tap_node field 'Search all sessions'
    select_node focused-field 'Search all sessions' >/dev/null
    clear_field 'Search all sessions'
    adb shell input text "$deep_target"
    dump_ui
    python3 "$scripts/ui.py" "$EVIDENCE/current.xml" field-value 'Search all sessions' "$deep_target"
    wait_for_text '1 result across all splits'
    wait_for_text "$deep_target"
    adb shell dumpsys input_method > "$EVIDENCE/search-ime.txt"
    adb shell dumpsys window > "$EVIDENCE/search-window.txt"
    python3 tools/search-layout/bounds.py \
        "$EVIDENCE/current.xml" \
        "$EVIDENCE/search-ime.txt" \
        "$EVIDENCE/search-window.txt" \
        "$deep_target" \
        "$deep_description" > "$EVIDENCE/search-keyboard.json"
    cat "$EVIDENCE/search-keyboard.json"
    shot search-match
    python3 "$scripts/ui.py" "$EVIDENCE/current.xml" contains '1 result across all splits' >/dev/null
    python3 "$scripts/ui.py" "$EVIDENCE/current.xml" reach-desc "$deep_description" | grep -q '^tap '
    cp "$EVIDENCE/current.xml" "$EVIDENCE/seed-search.xml"
    tap_desc 'Close session search'
    wait_for_absence 'Search all sessions'
    wait_for_absence '1 result across all splits'
    wait_for_text "$deep_target"
    shot search-cleared
    dump_ui
    if grep -F 'content-desc="Session actions"' "$EVIDENCE/current.xml"; then
        printf 'Inbox row still has a per-row menu button\n' >&2
        exit 1
    fi
    read -r row_x row_y <<< "$(select_node desc "$deep_description")"
    adb shell input swipe "$row_x" "$row_y" "$row_x" "$row_y" 800
    wait_for_text 'Mark as unread'
    wait_for_text 'End tmux session'
    shot row-long-press-actions
    cp "$EVIDENCE/current.xml" "$EVIDENCE/row-long-press-actions.xml"
    adb shell input keyevent KEYCODE_BACK
    wait_for_absence 'End tmux session'
    source "$scripts/pin-chat-drive.sh"
    sudo -u verifyssh tmux list-sessions -F '#{session_name}' > "$EVIDENCE/sessions-before-agent-picker.txt"
    tap_desc 'New session'
    wait_for_text 'Use this folder'
    adb shell input keyevent KEYCODE_BACK
    tap_text 'Use this folder'
    wait_for_text 'Claude Code'
    wait_for_text Shell
    shot start-agent-picker
    cp "$EVIDENCE/current.xml" "$EVIDENCE/start-agent-picker.xml"
    tap_text Back
    wait_for_text 'Use this folder'
    shot start-agent-back-to-folder
    cp "$EVIDENCE/current.xml" "$EVIDENCE/start-agent-back-to-folder.xml"
    sudo -u verifyssh tmux list-sessions -F '#{session_name}' > "$EVIDENCE/sessions-after-agent-picker.txt"
    cmp "$EVIDENCE/sessions-before-agent-picker.txt" "$EVIDENCE/sessions-after-agent-picker.txt"
    exit 0
fi
if [[ "$feature" == session-fresh-start.md ]]; then
    source "$scripts/session-fresh-start-drive.sh"
    exit 0
fi
tap_text verify-session
if [[ "$feature" == chat-resync.md ]]; then wait_for_text 'Message verify-session'; fi
if [[ "$feature" == host-restart.md ]]; then
    source "$scripts/host-restart-drive.sh"
fi
if [[ "$feature" == reader-version.md ]]; then
    source "$scripts/reader-version-drive.sh"
fi
if [[ "$feature" == claude-remote-control.md ]]; then
    source "$scripts/remote-control-drive.sh"
fi
if [[ "$feature" == ai-switch.md ]]; then
    source "$scripts/ai-switch-drive.sh"
fi
if [[ "$feature" == chat-identity.md ]]; then
    wait_for_text PROJECTION_READY_2532
    projection_event() {
        sudo -u verifyssh env GITHUB_ACTIONS=true HOME=/home/verifyssh python3 /home/verifyssh/projection-fixture.py "$1"
    }
    projection_assert() {
        projection_event read > "$EVIDENCE/projection-receipts-$1.json"
        shot "projection-$1"
        python3 tools/message-projection/ui.py "$EVIDENCE/current.xml" "$EVIDENCE/projection-receipts-$1.json" "$1" > "$EVIDENCE/projection-state-$1.json"
    }
    fill 'Message verify-session' PHONE_BEFORE_2532
    shot projection-before-draft
    tap_desc 'Send prompt'
    for attempt in {1..20}; do
        if projection_event accept-before > "$EVIDENCE/projection-accepted-before.json"; then break; fi
        sleep 1
    done
    wait_for_text REPLY_BEFORE_2532
    projection_assert before
    fill 'Message verify-session' PHONE_AFTER_2532
    shot projection-after-draft
    tap_desc 'Send prompt'
    for attempt in {1..20}; do
        if projection_event accept-after > "$EVIDENCE/projection-accepted-after.json"; then break; fi
        sleep 1
    done
    wait_for_text REPLY_AFTER_2532
    projection_assert fresh
    projection_event catchup > "$EVIDENCE/projection-catchup-receipts.json"
    adb shell input keyevent KEYCODE_BACK
    wait_for_text Inbox
    tap_text All
    tap_text verify-session
    wait_for_text REPLY_AFTER_2532
    projection_assert catchup
    adb shell am force-stop "$package"
    adb shell am start -n "$package/dev.multiprompt.companion.MainActivity"
    wait_for_text 'Use without account (debug)'
    tap_text 'Use without account (debug)'
    wait_for_text Inbox
    tap_text All
    tap_text verify-session
    wait_for_text REPLY_AFTER_2532
    projection_assert reconnect
    python3 - "$EVIDENCE" <<'PROJECTION_PROOF' | tee "$EVIDENCE/projection-proof.txt"
import json, sys
from pathlib import Path
root = Path(sys.argv[1])
states = {name: json.loads(root.joinpath('projection-state-' + name + '.json').read_text()) for name in ('before', 'fresh', 'catchup', 'reconnect')}
for name, state in states.items():
    expected = ['PHONE_BEFORE_2532', 'REPLY_BEFORE_2532'] + ([] if name == 'before' else ['Fresh start', 'PHONE_AFTER_2532', 'REPLY_AFTER_2532'])
    assert state['visible'] == expected, (name, state['visible'])
    assert state['occurrences'] == 1, (name, state['occurrences'])
assert states['reconnect']['phone_ids'] == states['fresh']['phone_ids'] == states['catchup']['phone_ids']
receipts = [len(json.loads(root.joinpath('projection-receipts-' + name + '.json').read_text())['accepted']) for name in ('before', 'fresh', 'catchup', 'reconnect')]
print('MESSAGE_PROJECTION_RECEIPTS_AND_ROWS_OK phases=' + ','.join(states) + ' receipts=' + ','.join(str(count) for count in receipts) +
      ' reconnect_visible=' + ','.join(states['reconnect']['visible']) + ' occurrences=1')
PROJECTION_PROOF
    exit 0
fi
if [[ "$feature" == chat-shared.md ]]; then
    [[ "${GITHUB_ACTIONS:-}" == true ]]
    sudo -u verifyssh env GITHUB_ACTIONS=true HOME=/home/verifyssh python3 /home/verifyssh/shared-evidence.py engine-info > "$EVIDENCE/shared-engine-info.json"
    jq -e '.engine_info.generation >= 22 and .bundle_bytes == 224961 and .bundle_sha256 == "999ef191b364af22994311f4d8b168e22c67a7103585a0c22e0e9c1cc7a9c316"' "$EVIDENCE/shared-engine-info.json" >/dev/null
    wait_for_text 'Ready for queued messages.'
    if [[ "${EXPECT_SHARED_MISSING:-}" != true ]]; then
        link_blocked=true
        sudo iptables -I INPUT -p tcp --dport 2222 -j DROP
        sudo iptables -I OUTPUT -p tcp --sport 2222 -j DROP
        wait_for_text Retry
        shot shared-link-down
    fi
    fill 'Message verify-session' SHARED_PHONE_SYNTHETIC
    tap_desc 'Send prompt'
    if [[ "$link_blocked" == true ]]; then
        wait_for_text 'Waiting for chat connection'
        shot shared-link-waiting
        sudo -u verifyssh env GITHUB_ACTIONS=true HOME=/home/verifyssh python3 /home/verifyssh/shared-evidence.py read > "$EVIDENCE/shared-link-down-host.json"
        jq -e '[.rows[] | select(.body == "SHARED_PHONE_SYNTHETIC")] | length == 0' "$EVIDENCE/shared-link-down-host.json" >/dev/null
        sudo iptables -L INPUT -v -n > "$EVIDENCE/shared-link-drop-input.txt"
        sudo iptables -L OUTPUT -v -n > "$EVIDENCE/shared-link-drop-output.txt"
        restore_chat_link
    fi
    for attempt in {1..30}; do
        sudo -u verifyssh env GITHUB_ACTIONS=true HOME=/home/verifyssh python3 /home/verifyssh/shared-evidence.py read > "$EVIDENCE/shared-phone.json"
        jq -e '(.epoch | type) == "number" and (.rows | type) == "array"' "$EVIDENCE/shared-phone.json" >/dev/null
        if jq -e '[.rows[] | select(.body == "SHARED_PHONE_SYNTHETIC" and .state == "queued")] | length == 1' "$EVIDENCE/shared-phone.json" >/dev/null; then break; fi
        sleep 1
    done
    if ! jq -e '[.rows[] | select(.body == "SHARED_PHONE_SYNTHETIC" and .state == "queued")] | length == 1' "$EVIDENCE/shared-phone.json" >/dev/null; then
        printf 'SHARED_HOST_ADMISSION_MISSING\n' | tee "$EVIDENCE/shared-negative-marker.txt"
        exit 1
    fi
    if [[ "${EXPECT_SHARED_MISSING:-}" != true ]]; then
        wait_for_absence 'Waiting for chat connection'
        wait_for_absence Retry
        shot shared-link-recovered
        cp "$EVIDENCE/current.xml" "$EVIDENCE/shared-link-recovered.xml"
        python3 "$scripts/ui.py" "$EVIDENCE/current.xml" field-value 'Message verify-session' ''
        printf 'CHAT_LINK_RECOVERY_OK\n' | tee "$EVIDENCE/shared-link-recovery.txt"
    fi
    sudo -u verifyssh env GITHUB_ACTIONS=true HOME=/home/verifyssh python3 /home/verifyssh/shared-evidence.py desktop-submit > "$EVIDENCE/shared-desktop-submit.json"
    if ! wait_for_text SHARED_DESKTOP_SYNTHETIC; then
        if [[ "${EXPECT_SHARED_MISSING:-}" == true ]]; then
            sudo -u verifyssh env GITHUB_ACTIONS=true HOME=/home/verifyssh python3 /home/verifyssh/shared-evidence.py read > "$EVIDENCE/shared-remote-missing-host.json"
            dump_ui
            cp "$EVIDENCE/current.xml" "$EVIDENCE/shared-remote-missing-ui.xml"
            if python3 "$scripts/shared-remote-oracle.py" "$EVIDENCE/shared-remote-missing-host.json" "$EVIDENCE/shared-remote-missing-ui.xml"; then
                printf 'SHARED_REMOTE_MESSAGE_NOT_VISIBLE\n' | tee "$EVIDENCE/shared-negative-marker.txt"
            fi
        fi
        exit 1
    fi
    sudo -u verifyssh env GITHUB_ACTIONS=true HOME=/home/verifyssh python3 /home/verifyssh/shared-evidence.py read > "$EVIDENCE/shared-before-reset.json"
    jq -e '(.rows | length) == 2 and ([.rows[] | select(.state == "queued" and (.id | length) > 0 and (.attempt | length) > 0)] | length) == 2 and ([.rows[].id] | unique | length) == 2' "$EVIDENCE/shared-before-reset.json" >/dev/null
    fill 'Message verify-session' DRAFT_PRESERVED_SYNTHETIC
    shot shared-before-reset
    sudo -u verifyssh env GITHUB_ACTIONS=true HOME=/home/verifyssh python3 /home/verifyssh/shared-evidence.py read codex > "$EVIDENCE/shared-codex-before-claude-reset.json"
    tap_desc 'Session actions'
    tap_text 'Reset this chat'
    for attempt in {1..30}; do
        sudo -u verifyssh env GITHUB_ACTIONS=true HOME=/home/verifyssh python3 /home/verifyssh/shared-evidence.py read > "$EVIDENCE/shared-after-reset.json"
        if jq -e '[.rows[] | select(.state == "cancelled")] | length == 2' "$EVIDENCE/shared-after-reset.json" >/dev/null; then break; fi
        sleep 1
    done
    jq -e '(.epoch | type) == "number" and (.rows | type) == "array"' "$EVIDENCE/shared-after-reset.json" >/dev/null
    if ! python3 - "$EVIDENCE/shared-before-reset.json" "$EVIDENCE/shared-after-reset.json" <<'PYSHAREDORACLE'
import json, sys
before, after = [json.load(open(path)) for path in sys.argv[1:]]
assert after['epoch'] == before['epoch'] + 1
assert len(before['rows']) == len(after['rows']) == 2
assert all(row['state'] == 'cancelled' for row in after['rows'])
assert {(row['id'], row['attempt']) for row in before['rows']} == {(row['id'], row['attempt']) for row in after['rows']}
PYSHAREDORACLE
    then
        printf 'SHARED_HOST_RESET_NOT_APPLIED\n' | tee "$EVIDENCE/shared-negative-marker.txt"
        exit 1
    fi
    python3 - "$EVIDENCE/shared-before-reset.json" "$EVIDENCE/shared-after-reset.json" <<'PYSHARED'
import json, sys
before, after = [json.load(open(path)) for path in sys.argv[1:]]
assert after['epoch'] == before['epoch'] + 1
assert {(row['id'], row['attempt']) for row in before['rows']} == {(row['id'], row['attempt']) for row in after['rows']}
PYSHARED
    wait_for_absence SHARED_PHONE_SYNTHETIC
    wait_for_absence SHARED_DESKTOP_SYNTHETIC
    shot shared-after-reset
    sudo -u verifyssh env GITHUB_ACTIONS=true HOME=/home/verifyssh python3 /home/verifyssh/shared-evidence.py read codex > "$EVIDENCE/shared-codex-after-claude-reset.json"
    cmp "$EVIDENCE/shared-codex-before-claude-reset.json" "$EVIDENCE/shared-codex-after-claude-reset.json"
    for neighbor in neighbor codex-neighbor; do
        sudo -u verifyssh env GITHUB_ACTIONS=true HOME=/home/verifyssh python3 /home/verifyssh/shared-evidence.py read "$neighbor" > "$EVIDENCE/shared-$neighbor-after-claude.json"
        cmp "$EVIDENCE/shared-$neighbor-before.json" "$EVIDENCE/shared-$neighbor-after-claude.json"
    done
    grep -F 'DRAFT_PRESERVED_SYNTHETIC' "$EVIDENCE/current.xml" >/dev/null
    sudo -u verifyssh tmux capture-pane -pt verify-session > "$EVIDENCE/shared-terminal.txt"
    grep -F 'FIXTURE_OWNED_DRAFT' "$EVIDENCE/shared-terminal.txt" >/dev/null
    adb shell input keyevent KEYCODE_BACK
    wait_for_text Inbox
    tap_text codex-native
    wait_for_text CODEX_TRANSCRIPT_ONLY_codex
    fill 'Message codex-native' SHARED_CODEX_PHONE
    tap_desc 'Send prompt'
    for attempt in {1..30}; do
        sudo -u verifyssh env GITHUB_ACTIONS=true HOME=/home/verifyssh python3 /home/verifyssh/shared-evidence.py read codex > "$EVIDENCE/shared-codex-phone.json"
        if jq -e '[.rows[] | select(.body == "SHARED_CODEX_PHONE" and .state == "queued")] | length == 1' "$EVIDENCE/shared-codex-phone.json" >/dev/null; then break; fi
        sleep 1
    done
    jq -e '[.rows[] | select(.body == "SHARED_CODEX_PHONE" and .state == "queued")] | length == 1' "$EVIDENCE/shared-codex-phone.json" >/dev/null
    sudo -u verifyssh env GITHUB_ACTIONS=true HOME=/home/verifyssh python3 /home/verifyssh/shared-evidence.py desktop-submit codex > "$EVIDENCE/shared-codex-desktop-submit.json"
    wait_for_text SHARED_CODEX_DESKTOP
    sudo -u verifyssh env GITHUB_ACTIONS=true HOME=/home/verifyssh python3 /home/verifyssh/shared-evidence.py read codex > "$EVIDENCE/shared-codex-before-restart.json"
    jq -e '(.rows | length) == 2 and ([.rows[] | select(.state == "queued" and (.id | length) > 0 and (.attempt | length) > 0)] | length) == 2 and ([.rows[].id] | unique | length) == 2' "$EVIDENCE/shared-codex-before-restart.json" >/dev/null
    relaunch_app
    wait_for_text codex-native
    tap_text codex-native
    wait_for_text SHARED_CODEX_PHONE
    wait_for_text SHARED_CODEX_DESKTOP
    sudo -u verifyssh env GITHUB_ACTIONS=true HOME=/home/verifyssh python3 /home/verifyssh/shared-evidence.py read codex > "$EVIDENCE/shared-codex-after-restart.json"
    cmp "$EVIDENCE/shared-codex-before-restart.json" "$EVIDENCE/shared-codex-after-restart.json"
    shot shared-codex-before-reset
    tap_desc 'Session actions'
    tap_text 'Reset this chat'
    for attempt in {1..30}; do
        sudo -u verifyssh env GITHUB_ACTIONS=true HOME=/home/verifyssh python3 /home/verifyssh/shared-evidence.py read codex > "$EVIDENCE/shared-codex-after-reset.json"
        if jq -e '[.rows[] | select(.state == "cancelled")] | length == 2' "$EVIDENCE/shared-codex-after-reset.json" >/dev/null; then break; fi
        sleep 1
    done
    python3 - "$EVIDENCE/shared-codex-before-restart.json" "$EVIDENCE/shared-codex-after-reset.json" <<'PYCODEXSHARED'
import json, sys
before, after = [json.load(open(path)) for path in sys.argv[1:]]
assert before['provider'] == after['provider'] == 'codex' and before['sid'] == after['sid'] == '25340000-0000-4000-8000-000000000001'
assert after['epoch'] == before['epoch'] + 1
assert len(before['rows']) == len(after['rows']) == 2
assert all(row['state'] == 'cancelled' for row in after['rows'])
assert {(row['id'], row['attempt']) for row in before['rows']} == {(row['id'], row['attempt']) for row in after['rows']}
PYCODEXSHARED
    wait_for_absence SHARED_CODEX_PHONE
    wait_for_absence SHARED_CODEX_DESKTOP
    shot shared-codex-after-reset
    sudo -u verifyssh env GITHUB_ACTIONS=true HOME=/home/verifyssh python3 /home/verifyssh/shared-evidence.py read neighbor > "$EVIDENCE/shared-neighbor-after.json"
    cmp "$EVIDENCE/shared-neighbor-before.json" "$EVIDENCE/shared-neighbor-after.json"
    sudo -u verifyssh env GITHUB_ACTIONS=true HOME=/home/verifyssh python3 /home/verifyssh/shared-evidence.py read codex-neighbor > "$EVIDENCE/shared-codex-neighbor-after.json"
    cmp "$EVIDENCE/shared-codex-neighbor-before.json" "$EVIDENCE/shared-codex-neighbor-after.json"
    for neighbor in neighbor codex-neighbor; do
        python3 - "$EVIDENCE/shared-$neighbor-before.json" "$EVIDENCE/shared-$neighbor-mutated.json" <<'PYNEIGHBOR'
import json, sys
with open(sys.argv[1]) as source:
    before = json.load(source)
assert len(before['rows']) == 1 and before['rows'][0]['attempt']
original_epoch, original_seq = before['epoch'], before['seq']
before['rows'][0]['state'] = 'cancelled'
assert (before['epoch'], before['seq']) == (original_epoch, original_seq)
with open(sys.argv[2], 'w') as target:
    print(json.dumps(before), file=target)
PYNEIGHBOR
        if cmp -s "$EVIDENCE/shared-$neighbor-before.json" "$EVIDENCE/shared-$neighbor-mutated.json"; then
            echo 'Neighbor oracle accepted a changed row' >&2
            exit 1
        fi
    done
    sudo -u verifyssh env GITHUB_ACTIONS=true HOME=/home/verifyssh python3 /home/verifyssh/shared-evidence.py read claude > "$EVIDENCE/shared-claude-after-codex-reset.json"
    cmp "$EVIDENCE/shared-after-reset.json" "$EVIDENCE/shared-claude-after-codex-reset.json"
    printf 'SHARED_STORE_RESET_OK\n' | tee "$EVIDENCE/shared-result.txt"
    if [[ "${VERIFY_SIDE:-}" != parent ]]; then
        adb install -r -g app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
        adb shell am instrument -w -r -e class dev.multiprompt.companion.reader.ChatHistoryActorTest#settledResetRecoveryCannotStartAnotherReset \
            dev.multiprompt.companion.debug.test/androidx.test.runner.AndroidJUnitRunner | tee "$EVIDENCE/reset-recovery-instrumentation.txt"
        grep -F 'OK (1 test)' "$EVIDENCE/reset-recovery-instrumentation.txt"
    fi
    exit 0
fi
if [[ "$feature" == chat-working.md ]]; then
    wait_for_text WORKING_DOTS_READY
    python3 tools/working-dots/drive.py
    exit 0
fi
if [[ "$feature" == session-gestures.md || "$feature" == session-summaries.md ]]; then
    wait_for_text GESTURE_REPLY_TARGET
    python3 tools/session-gestures/drive.py
    exit 0
fi
if [[ "$feature" == chat-choices.md ]]; then
    wait_for_text 'Which route should we use?'
    shot structured-question-before
    tap_node text-containing 'Use the current account'
    wait_receipt 'VERIFY_QUESTION_KEY:2'
    wait_for_text 'What should we keep?'
    shot multiple-question-before
    tap_node text-containing 'History'
    tap_node text-containing 'Settings'
    tap_node field Other
    adb shell input text Custom
    adb shell input keyevent KEYCODE_BACK
    tap_text 'Submit answer'
    wait_receipt 'VERIFY_MULTI:{"other": "Custom", "selected": [0, 1]}'
    wait_for_text 'Structured questions answered.'
    wait_for_absence 'Submit answer'
    shot structured-questions-after
    adb shell input swipe 190 300 190 680 500
    wait_for_text 'First route'
    shot ordinary-lists
    python3 - "$EVIDENCE/current.xml" <<'PLAINLISTS'
import sys
import xml.etree.ElementTree as ET
root = ET.parse(sys.argv[1]).getroot()
parents = {child: parent for parent in root.iter() for child in parent}
for text in ['First route', 'Second route', 'Ordinary bullet']:
    node = next(node for node in root.iter('node') if node.get('text') == text)
    while node is not None:
        assert node.get('clickable') != 'true', (text, node.attrib)
        node = parents.get(node)
assert any(node.get('text') == '1.' for node in root.iter('node'))
print('ORDINARY_LISTS_HAVE_NO_ANSWER_CARDS')
PLAINLISTS
    sudo cat /home/verifyssh/receipts.txt > "$EVIDENCE/receipts.txt"
    python3 - "$EVIDENCE/receipts.txt" <<'CHOICES'
import sys
from pathlib import Path
rows = Path(sys.argv[1]).read_text().splitlines()
assert rows == ["VERIFY_QUESTION_KEY:2", 'VERIFY_MULTI:{"other": "Custom", "selected": [0, 1]}'], rows
print("STRUCTURED_QUESTION_SENDS_VERIFIED")
CHOICES
    sudo -u verifyssh tmux capture-pane -pt verify-session > "$EVIDENCE/tmux-final.txt"
    printf 'FEATURE VERIFIED: %s\n' "$feature"
    exit 0
fi
if [[ "$feature" == chat-cancel.md ]]; then
    if [[ "$package" != dev.multiprompt.companion ]]; then
        adb shell 'echo $$ > /sdcard/cancel-record.pid; exec screenrecord --time-limit 0 /sdcard/cancel-proof.mp4' &
        recording_client=$!
    fi
    wait_for_text VERIFY_READY_1010
    wait_for_text 'Ready for cancel tests.'
    shot cancel-ready
    for word in CANCEL_KEEP_ONE CANCEL_TARGET_TWO CANCEL_KEEP_THREE; do
        fill 'Message verify-session' "$word"
        tap_desc 'Send prompt'
        wait_for_text "$word"
    done
    shot cancel-waiting
    sudo -u verifyssh python3 /home/verifyssh/cancel-proof.py host waiting > "$EVIDENCE/cancel-waiting.json"
    python3 "$scripts/cancel-proof.py" ui "$EVIDENCE/current.xml" "$EVIDENCE/cancel-waiting.json"
    sudo -u verifyssh tmux capture-pane -pt verify-session > "$EVIDENCE/cancel-draft-before.txt"
    grep -Fx '❯ FIXTURE_OWNED_DRAFT' "$EVIDENCE/cancel-draft-before.txt"
    sudo test ! -s /home/verifyssh/receipts.txt
    read -r cancel_x cancel_y <<< "$(select_node text CANCEL_TARGET_TWO)"
    adb shell input swipe "$cancel_x" "$cancel_y" "$cancel_x" "$cancel_y" 900
    wait_for_text 'Cancel message'
    shot cancel-menu
    tap_text 'Cancel message'
    wait_for_absence CANCEL_TARGET_TWO
    shot cancel-cancelled
    sudo -u verifyssh python3 /home/verifyssh/cancel-proof.py host cancelled > "$EVIDENCE/cancel-cancelled.json"
    python3 "$scripts/cancel-proof.py" ui "$EVIDENCE/current.xml" "$EVIDENCE/cancel-cancelled.json"
    sudo -u verifyssh tmux capture-pane -pt verify-session > "$EVIDENCE/cancel-draft-after.txt"
    diff "$EVIDENCE/cancel-draft-before.txt" "$EVIDENCE/cancel-draft-after.txt"
    sudo test ! -s /home/verifyssh/receipts.txt
    sudo -u verifyssh touch /home/verifyssh/cancel-ready
    wait_receipt VERIFY_RECEIVED:CANCEL_KEEP_ONE
    wait_receipt VERIFY_RECEIVED:CANCEL_KEEP_THREE
    wait_for_text 'Received CANCEL_KEEP_THREE'
    shot cancel-delivered
    sudo -u verifyssh python3 /home/verifyssh/cancel-proof.py host delivered > "$EVIDENCE/cancel-delivered.json"
    python3 "$scripts/cancel-proof.py" ui "$EVIDENCE/current.xml" "$EVIDENCE/cancel-delivered.json"
    if sudo grep -F CANCEL_TARGET_TWO /home/verifyssh/receipts.txt; then exit 1; fi
    python3 - <<'PROOF'
from pathlib import Path
import subprocess
rows = subprocess.check_output(['sudo', 'cat', '/home/verifyssh/receipts.txt'], text=True).splitlines()
assert rows == ['VERIFY_RECEIVED:CANCEL_KEEP_ONE', 'VERIFY_RECEIVED:CANCEL_KEEP_THREE'], rows
PROOF
    read -r cancel_x cancel_y <<< "$(select_node text CANCEL_KEEP_THREE)"
    adb shell input swipe "$cancel_x" "$cancel_y" "$cancel_x" "$cancel_y" 900
    wait_for_text Reply
    shot delivered-menu
    if python3 "$scripts/ui.py" "$EVIDENCE/current.xml" contains 'Cancel message'; then exit 1; fi
    adb shell input keyevent 4
    if [[ "$package" != dev.multiprompt.companion ]]; then
        remote_recording=$(adb shell cat /sdcard/cancel-record.pid | tr -d '\r')
        [[ "$remote_recording" =~ ^[0-9]+$ ]]
        reap_recorder "$recording_client" "$remote_recording"
        recording_client=
        adb pull /sdcard/cancel-proof.mp4 "$EVIDENCE/cancel-proof.mp4"
    fi
    printf 'FEATURE VERIFIED: %s\n' "$feature"
    exit 0
fi

if [[ "$feature" == chat-codex.md ]]; then
    reader_counts() {
        local name=$1 session=$2 stage=$3
        sudo cat /home/verifyssh/reader-requests.jsonl > "$EVIDENCE/$name-$stage-requests.jsonl"
        python3 tools/reader-ownership/receipts.py count "$EVIDENCE/$name-$stage-requests.jsonl" "$session" > "$EVIDENCE/$name-$stage.json"
    }
    reader_lifecycle() {
        local name=$1 session=$2 marker="HOST_WHILE_HIDDEN_$1"
        sleep 3
        reader_counts "$name" "$session" visible
        adb shell input keyevent KEYCODE_HOME
        sleep 3
        reader_counts "$name" "$session" hidden-before
        sudo -u verifyssh tmux send-keys -t "=$session:" -l "$marker"
        sudo -u verifyssh tmux send-keys -t "=$session:" Enter
        sleep 4
        reader_counts "$name" "$session" hidden-after
        python3 tools/reader-ownership/receipts.py hidden "$EVIDENCE/$name-hidden-before.json" "$EVIDENCE/$name-hidden-after.json" | tee "$EVIDENCE/$name-hidden-result.txt"
        adb shell am start -W -n "$package/dev.multiprompt.companion.MainActivity"
        wait_for_text "CODEX_REPLY_${name}_$marker" 0
        shot "$name-reader-resumed"
        python3 tools/reader-ownership/receipts.py ui "$EVIDENCE/$(printf %02d "$step")-$name-reader-resumed.xml" "CODEX_REPLY_${name}_$marker" --append "$EVIDENCE/reader-ui.json"
        reader_counts "$name" "$session" resumed
        python3 tools/reader-ownership/receipts.py resumed "$EVIDENCE/$name-hidden-after.json" "$EVIDENCE/$name-resumed.json" | tee "$EVIDENCE/$name-resumed-result.txt"
    }
    : > "$FIXTURE/recorder.pid"
    adb shell 'screenrecord --time-limit 180 --bit-rate 2000000 /sdcard/chat-catchup.mp4 & echo $!; wait' > "$FIXTURE/recorder.pid" &
    recorder_client=$!
    for attempt in {1..20}; do
        recorder_pid=$(tr -d '\r' < "$FIXTURE/recorder.pid")
        [[ "$recorder_pid" =~ ^[0-9]+$ ]] && break
        sleep 1
    done
    [[ "$recorder_pid" =~ ^[0-9]+$ ]]
    for mode in hax codex; do
        if [[ "$mode" == codex ]]; then
            tap_desc Back
            wait_for_text Inbox
            tap_text codex-native
        fi
        wait_for_text "CODEX_TRANSCRIPT_ONLY_$mode"
        shot "codex-$mode-desktop-post"
        destination=verify-session
        receipt=receipts.txt
        if [[ "$mode" == codex ]]; then destination=codex-native; receipt=codex-receipts.txt; fi
        fill "Message $destination" PHONE_CODEX
        tap_desc 'Send prompt'
        started=$(date +%s%N)
        wait_for_text "CODEX_REPLY_${mode}_PHONE_CODEX" 0
        finished=$(date +%s%N)
        sudo grep -Fx 'VERIFY_RECEIVED:PHONE_CODEX' "/home/verifyssh/$receipt" > "$EVIDENCE/$mode-receipt.txt"
        published=$(sudo cat "/home/verifyssh/$mode-reply-ns.txt")
        elapsed=$(( (finished - published) / 1000000 ))
        printf '%s\n' "$elapsed" > "$EVIDENCE/$mode-visible-ms.txt"
        [[ "$elapsed" -ge 0 && "$elapsed" -le 5000 ]]
        shot "codex-$mode-phone-reply"
        python3 tools/reader-ownership/receipts.py ui "$EVIDENCE/$(printf %02d "$step")-codex-$mode-phone-reply.xml" "CODEX_REPLY_${mode}_PHONE_CODEX" --append "$EVIDENCE/reader-ui.json"
        if [[ "$mode" == hax ]]; then reader_lifecycle hax verify-session; fi
        if [[ "$mode" == codex ]]; then
            sleep 3
            reader_counts hax verify-session switched-before
            sleep 4
            reader_counts hax verify-session switched-after
            python3 tools/reader-ownership/receipts.py hidden "$EVIDENCE/hax-switched-before.json" "$EVIDENCE/hax-switched-after.json" | tee "$EVIDENCE/hax-switched-result.txt"
        fi
        sudo -u verifyssh tmux capture-pane -pt "$destination" > "$EVIDENCE/$mode-terminal.txt"
        test -s "$EVIDENCE/$mode-terminal.txt"
        if grep -F "CODEX_REPLY_${mode}_PHONE_CODEX" "$EVIDENCE/$mode-terminal.txt"; then
            exit 1
        else
            [[ $? -eq 1 ]]
        fi
    done
    tap_desc Back
    wait_for_text Inbox
    tap_text verify-session
    sudo -u verifyssh tmux send-keys -t '=verify-session:' -l AFTER_SECOND_READER_CLOSE
    sudo -u verifyssh tmux send-keys -t '=verify-session:' Enter
    wait_for_text CODEX_REPLY_hax_AFTER_SECOND_READER_CLOSE
    sudo grep -Fx 'VERIFY_RECEIVED:AFTER_SECOND_READER_CLOSE' /home/verifyssh/receipts.txt > "$EVIDENCE/reader-second-close-receipt.txt"
    shot reader-after-second-close
    python3 tools/reader-ownership/receipts.py ui "$EVIDENCE/$(printf %02d "$step")-reader-after-second-close.xml" CODEX_REPLY_hax_AFTER_SECOND_READER_CLOSE --append "$EVIDENCE/reader-ui.json"
    tap_desc Back
    wait_for_text Inbox
    tap_text claude-control
    wait_for_text 'CODEX_TRANSCRIPT_ONLY_claude'
    fill 'Message claude-control' CLAUDE_CONTROL
    tap_desc 'Send prompt'
    wait_for_text 'CODEX_REPLY_claude_CLAUDE_CONTROL'
    reader_lifecycle claude claude-control
    wait_for_absence Queued
    tap_desc 'Session actions'
    wait_for_text 'Reset this chat'
    tap_text 'Reset this chat'
    wait_for_text 'CODEX_REPLY_claude_CLAUDE_CONTROL'
    sudo grep -Fx 'VERIFY_RECEIVED:CLAUDE_CONTROL' /home/verifyssh/claude-receipts.txt > "$EVIDENCE/claude-receipt.txt"
    shot claude-compatible
    source tools/pane-stream/drive.sh
    printf 'ANDROID_CODEX_READ_SEND_CLAUDE_OK\n' | tee "$EVIDENCE/codex-result.txt"
    exit 0
fi
if [[ "$feature" == chat-queued.md || "$feature" == chat-clear.md || "$feature" == send-blocked.md ]]; then
    [[ "${GITHUB_ACTIONS:-}" == true ]]
    wait_for_text VERIFY_READY_1008
else
    wait_for_text VERIFY_READY_528
fi
shot reader-ready
if [[ "$feature" == robot-faces.md ]]; then
    select_node text verify-session
    "$scripts/mpa" proof --name robot-chat-title --require-text verify-session --require-desc 'Session actions' --forbid-desc 'Robot verify-session'
    tap_desc 'Session actions'
    "$scripts/mpa" proof --name robot-menu --require-text 'Remind Me…' --forbid-text 'Bot look'
    adb shell input keyevent KEYCODE_BACK
    shot robot-chat-title
    printf 'SIGNED_AVATAR_FREE_INBOX_AND_CHAT_VERIFIED\n' | tee "$EVIDENCE/robot-result.txt"
    exit 0
fi
if [[ "$feature" == chat-queued.md ]]; then
    wait_for_text 'Ready for queued messages.'
    shot queued-ready
    : > "$FIXTURE/recorder.pid"
    adb shell 'screenrecord --time-limit 0 --bit-rate 2000000 /sdcard/chat-catchup.mp4 & echo $!; wait' > "$FIXTURE/recorder.pid" &
    recorder_client=$!
    for attempt in {1..20}; do
        recorder_pid=$(head -1 "$FIXTURE/recorder.pid")
        [[ "$recorder_pid" =~ ^[0-9]+$ ]] && break
        sleep 0.1
    done
    [[ "$recorder_pid" =~ ^[0-9]+$ ]]
    queue_states() {
        local attempt
        for attempt in {1..60}; do
            if sudo env GITHUB_ACTIONS="$GITHUB_ACTIONS" python3 "$scripts/queue-evidence.py" "$@" > "$EVIDENCE/queue-state.tmp" 2>/dev/null; then
                cat "$EVIDENCE/queue-state.tmp"
                return
            fi
            sleep 1
        done
        sudo env GITHUB_ACTIONS="$GITHUB_ACTIONS" python3 "$scripts/queue-evidence.py" "$@"
        return 1
    }
    queue_ui() {
        local expected=$1 name=$2 attempt
        for attempt in {1..30}; do
            dump_ui
            if python3 "$scripts/queued.py" "$EVIDENCE/current.xml" "$expected" "$name" "$EVIDENCE/queue-state.tmp" "$EVIDENCE/queue-ui-$name.json" >/dev/null 2>&1; then return; fi
            sleep 1
        done
        python3 "$scripts/queued.py" "$EVIDENCE/current.xml" "$expected" "$name" "$EVIDENCE/queue-state.tmp" "$EVIDENCE/queue-ui-$name.json"
    }
    provider_event() { sudo -u verifyssh env GITHUB_ACTIONS="$GITHUB_ACTIONS" HOME=/home/verifyssh python3 /home/verifyssh/queued-console.py "$1"; }
    fixture_counts() {
        python3 - "$1" "$2" <<'QUEUE_COUNTS'
import json
import re
import subprocess
import sys
expected_inputs = [] if sys.argv[1] == '-' else sys.argv[1].split(',')
expected_receipts = [] if sys.argv[2] == '-' else sys.argv[2].split(',')
inputs = subprocess.check_output(['sudo', 'cat', '/home/verifyssh/receipts.txt'], text=True).splitlines()
assert inputs == ['VERIFY_RECEIVED:' + text for text in expected_inputs], inputs
raw = subprocess.check_output(['sudo', 'cat', '/home/verifyssh/.claude/projects/-home-verifyssh-queued-work/a1b2c3d4-1008-4000-8000-000000001008.jsonl'], text=True)
rows = [json.loads(line) for line in raw.splitlines()]
receipts = [re.sub(r'\n\[mp:[0-9a-f]{16}\]\s*$', '', row['attachment']['prompt']) for row in rows if row.get('type') == 'attachment' and row.get('attachment', {}).get('type') == 'queued_command' and not row.get('isSidechain')]
assert receipts == expected_receipts, receipts
QUEUE_COUNTS
    }
    reopen_marker() {
        adb shell input keyevent KEYCODE_BACK
        wait_for_text Inbox
        tap_text verify-session
        provider_event "marker:$1"
        wait_for_text "$1"
    }
    fill 'Message verify-session' WAITING_ONE
    tap_desc 'Send prompt'
    wait_for_text WAITING_ONE
    fill 'Message verify-session' WAITING_TWO
    tap_desc 'Send prompt'
    wait_for_text WAITING_TWO
    queue_states waiting queued queued | tee "$EVIDENCE/queue-pending.json"
    queue_ui 2 QUEUE_WAITING
    shot queued-waiting
    sudo -u verifyssh tmux capture-pane -pt verify-session > "$EVIDENCE/draft-before.txt"
    grep -F '❯ FIXTURE_OWNED_DRAFT' "$EVIDENCE/draft-before.txt"
    fixture_counts - -
    provider_event clear-draft
    wait_receipt 'VERIFY_RECEIVED:WAITING_ONE'
    queue_states waiting sent queued | tee "$EVIDENCE/queue-submitted.json"
    queue_ui 1 QUEUE_SUBMITTED
    shot queued-submitted
    sudo -u verifyssh tmux capture-pane -pt verify-session > "$EVIDENCE/native-queue-blocked.txt"
    grep -F 'edit queued messages' "$EVIDENCE/native-queue-blocked.txt"
    fixture_counts WAITING_ONE -
    provider_event clear-hint
    sudo -u verifyssh tmux capture-pane -pt verify-session > "$EVIDENCE/native-hint-cleared.txt"
    grep -E '^❯[[:space:]]*$' "$EVIDENCE/native-hint-cleared.txt"
    if grep -F 'edit queued messages' "$EVIDENCE/native-hint-cleared.txt"; then
        exit 1
    else
        [[ $? -eq 1 ]]
    fi
    reopen_marker BEFORE_CONSUMPTION_MARKER
    queue_states waiting sent queued | tee "$EVIDENCE/queue-after-resync.json"
    queue_ui 1 QUEUE_SUBMITTED
    fixture_counts WAITING_ONE -
    shot queued-after-resync
    provider_event consume:WAITING_ONE
    wait_receipt 'VERIFY_RECEIVED:WAITING_TWO'
    queue_states waiting started sent | tee "$EVIDENCE/queue-first-delivered.json"
    queue_ui 0 QUEUE_FIRST_DELIVERED
    fixture_counts WAITING_ONE,WAITING_TWO WAITING_ONE
    shot queued-first-delivered
    provider_event consume:WAITING_TWO
    queue_states waiting started started | tee "$EVIDENCE/queue-both-delivered.json"
    queue_ui 0 QUEUE_BOTH_DELIVERED
    fixture_counts WAITING_ONE,WAITING_TWO WAITING_ONE,WAITING_TWO
    shot queued-both-delivered
    provider_event reply
    wait_for_text 'Both messages received.'
    queue_ui 0 QUEUE_ANSWERED
    shot queued-answered
    fill 'Message verify-session' FOLLOWUP
    tap_desc 'Send prompt'
    wait_receipt 'VERIFY_RECEIVED:FOLLOWUP'
    queue_states followup sent | tee "$EVIDENCE/queue-followup-submitted.json"
    queue_ui 0 FOLLOWUP_SUBMITTED
    fixture_counts WAITING_ONE,WAITING_TWO,FOLLOWUP WAITING_ONE,WAITING_TWO
    provider_event consume:FOLLOWUP
    queue_states followup started | tee "$EVIDENCE/queue-followup-delivered.json"
    wait_for_text FOLLOWUP
    queue_ui 0 FOLLOWUP_DELIVERED
    fixture_counts WAITING_ONE,WAITING_TWO,FOLLOWUP WAITING_ONE,WAITING_TWO,FOLLOWUP
    reap_recorder "$recorder_client" "$recorder_pid" || true
    recorder_pid=
    recorder_client=
    adb pull /sdcard/chat-catchup.mp4 "$EVIDENCE/chat-catchup.mp4"
    python3 "$scripts/catchup.py" &
    catchup_pid=$!
    for attempt in {1..30}; do
        [[ -f "$EVIDENCE/catchup-monitor-ready" ]] && break
        kill -0 "$catchup_pid"
        sleep 1
    done
    [[ -f "$EVIDENCE/catchup-monitor-ready" ]]
    provider_event followup
    wait "$catchup_pid"
    shot catchup-finished
    fill 'Message verify-session' UNCERTAIN_ONE
    tap_desc 'Send prompt'
    wait_for_text UNCERTAIN_ONE
    fill 'Message verify-session' UNCERTAIN_TWO
    tap_desc 'Send prompt'
    wait_receipt 'VERIFY_RECEIVED:UNCERTAIN_ONE'
    queue_states uncertain sent queued | tee "$EVIDENCE/queue-uncertain.json"
    queue_ui 1 UNCERTAIN_SUBMITTED
    fixture_counts WAITING_ONE,WAITING_TWO,FOLLOWUP,UNCERTAIN_ONE WAITING_ONE,WAITING_TWO,FOLLOWUP
    provider_event clear-hint
    sudo -u verifyssh tmux capture-pane -pt verify-session > "$EVIDENCE/uncertain-hint-cleared.txt"
    grep -E '^❯[[:space:]]*$' "$EVIDENCE/uncertain-hint-cleared.txt"
    if grep -F 'edit queued messages' "$EVIDENCE/uncertain-hint-cleared.txt"; then
        exit 1
    else
        [[ $? -eq 1 ]]
    fi
    reopen_marker UNCERTAIN_MARKER_1
    queue_states uncertain sent queued | tee "$EVIDENCE/queue-uncertain-resync-1.json"
    queue_ui 1 UNCERTAIN_SUBMITTED
    fixture_counts WAITING_ONE,WAITING_TWO,FOLLOWUP,UNCERTAIN_ONE WAITING_ONE,WAITING_TWO,FOLLOWUP
    shot queued-uncertain-resync-1
    fill 'Message verify-session' PHONE_DRAFT_UNCERTAIN
    reopen_marker UNCERTAIN_MARKER_2
    queue_states uncertain sent queued | tee "$EVIDENCE/queue-uncertain-resync-2.json"
    queue_ui 1 UNCERTAIN_SUBMITTED
    dump_ui
    python3 - "$EVIDENCE/current.xml" "$package" <<'QUEUE_DRAFT'
import sys
import xml.etree.ElementTree as ET
root = ET.parse(sys.argv[1]).getroot()
assert any(node.get('package') == sys.argv[2] and node.get('class') == 'android.widget.EditText' and node.get('text') == 'PHONE_DRAFT_UNCERTAIN' for node in root.iter('node'))
QUEUE_DRAFT
    fixture_counts WAITING_ONE,WAITING_TWO,FOLLOWUP,UNCERTAIN_ONE WAITING_ONE,WAITING_TWO,FOLLOWUP
    sudo -u verifyssh tmux capture-pane -pt verify-session > "$EVIDENCE/uncertain-draft-after.txt"
    grep -E '^❯[[:space:]]*$' "$EVIDENCE/uncertain-draft-after.txt"
    if grep -F 'edit queued messages' "$EVIDENCE/uncertain-draft-after.txt"; then
        exit 1
    else
        [[ $? -eq 1 ]]
    fi
    shot queued-uncertain-resync-2
    queue_states waiting started started | tee "$EVIDENCE/queue-waiting-final.json"
    queue_states followup started | tee "$EVIDENCE/queue-followup-final.json"
    queue_states uncertain sent queued | tee "$EVIDENCE/queue-uncertain-final.json"
    queue_states all started started started sent queued | tee "$EVIDENCE/queue-all-final.json"
    sudo cat /home/verifyssh/receipts.txt > "$EVIDENCE/queued-receipts.txt"
    cp "$EVIDENCE/queued-receipts.txt" "$EVIDENCE/00-queue-receipts.txt"
    sudo cat /home/verifyssh/.claude/projects/-home-verifyssh-queued-work/a1b2c3d4-1008-4000-8000-000000001008.jsonl > "$EVIDENCE/queued-transcript.jsonl"
    sudo cat /home/verifyssh/shell-events.jsonl > "$EVIDENCE/shell-events.jsonl"
    python3 - "$EVIDENCE" <<'QUEUE_RESULT'
import json
import re
from pathlib import Path
import sys
root = Path(sys.argv[1])
consumed = ['WAITING_ONE', 'WAITING_TWO', 'FOLLOWUP']
inputs = root.joinpath('queued-receipts.txt').read_text().splitlines()
assert inputs == ['VERIFY_RECEIVED:' + text for text in consumed + ['UNCERTAIN_ONE']], inputs
rows = [json.loads(line) for line in root.joinpath('queued-transcript.jsonl').read_text().splitlines()]
receipts = [re.sub(r'\n\[mp:[0-9a-f]{16}\]\s*$', '', r['attachment']['prompt']) for r in rows if r.get('type') == 'attachment' and r.get('attachment', {}).get('type') == 'queued_command' and not r.get('isSidechain')]
assert receipts == consumed, receipts
waiting_names = ('queue-pending.json', 'queue-submitted.json', 'queue-after-resync.json', 'queue-first-delivered.json', 'queue-both-delivered.json', 'queue-waiting-final.json')
waiting = [json.loads(root.joinpath(name).read_text()) for name in waiting_names]
assert all([(r['id'], r['attempt']) for r in state] == [(r['id'], r['attempt']) for r in waiting[0]] for state in waiting)
assert [r['receipt_claims'] for r in waiting[-1]] == [r['receipt_claims'] for r in waiting[-2]]
uncertain_names = ('queue-uncertain.json', 'queue-uncertain-resync-1.json', 'queue-uncertain-resync-2.json', 'queue-uncertain-final.json')
uncertain = [json.loads(root.joinpath(name).read_text()) for name in uncertain_names]
assert all([(r['id'], r['attempt']) for r in state] == [(r['id'], r['attempt']) for r in uncertain[0]] for state in uncertain)
followup = [json.loads(root.joinpath(name).read_text()) for name in ('queue-followup-submitted.json', 'queue-followup-delivered.json', 'queue-followup-final.json')]
assert all(state[0]['id'] == followup[0][0]['id'] for state in followup)
assert followup[-1][0]['receipt_claims'] == followup[-2][0]['receipt_claims']
ids = [r['id'] for r in waiting[-1] + followup[-1] + uncertain[-1]]
assert len(ids) == len(set(ids)) == 5
all_final = json.loads(root.joinpath('queue-all-final.json').read_text())
assert [r['id'] for r in all_final] == ids
result = dict(consumed_positive=dict(inputs=consumed, synthetic_receipts=receipts, waiting=waiting, followup=followup),
              unresolved_tail=dict(inputs=['UNCERTAIN_ONE'], synthetic_receipts=[], states=uncertain),
              total_inputs=len(inputs), total_synthetic_receipts=len(receipts),
              harness_revision=__import__('os').environ['GITHUB_SHA'],
              app_source=root.joinpath('app-source-sha.txt').read_text().strip(),
              apk_sha256=root.joinpath('app-apk-sha256.txt').read_text().strip(),
              provider='simulated Claude; real SSH, tmux, client and embedded engine')
root.joinpath('queue-result.json').write_text(json.dumps(result, indent=2) + '\n')
ui = {phase: json.loads(root.joinpath('queue-ui-' + name + '.json').read_text()) for phase, name in [('queued', 'QUEUE_WAITING'), ('answered', 'QUEUE_ANSWERED')]}
root.joinpath('00-queue-ui.json').write_text(json.dumps(ui) + '\n')
print('QUEUE_JOURNEY_RESULT', json.dumps(result))
QUEUE_RESULT
    exit 0
fi
if [[ "$feature" == chat-clear.md ]]; then
    wait_for_text 'Ready for queued messages.'
    clear_provider_event() { sudo -u verifyssh env GITHUB_ACTIONS="$GITHUB_ACTIONS" HOME=/home/verifyssh python3 /home/verifyssh/queued-console.py "$1"; }
    clear_store_state() {
        sudo -u verifyssh env HOME=/home/verifyssh python3 - "$1" <<'CLEAR_STORE'
import importlib.util, json, sqlite3, sys
spec = importlib.util.spec_from_file_location('clear_reader', '/home/verifyssh/queue-reader.py')
reader = importlib.util.module_from_spec(spec)
spec.loader.exec_module(reader)
with sqlite3.connect(reader.message_store_path()) as db:
    rows = db.execute("SELECT text,state FROM shared_messages WHERE provider='claude' AND text IN ('CLEARED_BEFORE_2474','AFTER_CLEAR_2474') ORDER BY position").fetchall()
print(json.dumps(dict(rows)))
CLEAR_STORE
    }
    clear_screen() {
        local attempt
        for attempt in {1..30}; do
            dump_ui
            if python3 "$scripts/ui.py" "$EVIDENCE/current.xml" contains "$1"; then return; fi
            sleep 1
        done
        printf 'Timed out waiting for %s\n' "$1" >&2
        return 1
    }
    fill 'Message verify-session' CLEARED_BEFORE_2474
    tap_desc 'Send prompt'
    clear_screen CLEARED_BEFORE_2474
    shot clear-before
    clear_provider_event fail-messages
    clear_screen 'Not sent'
    for attempt in {1..30}; do
        dump_ui
        if python3 "$scripts/ui.py" "$EVIDENCE/current.xml" contains 'Send again' && python3 "$scripts/ui.py" "$EVIDENCE/current.xml" contains 'Remove'; then break; fi
        sleep 1
    done
    shot clear-not-sent
    dump_ui
    python3 - "$EVIDENCE/current.xml" <<'CLEAR_ACTIONS'
import sys
import xml.etree.ElementTree as ET
root = ET.parse(sys.argv[1]).getroot()
texts = [node.get('text') for node in root.iter('node')]
assert texts.count('CLEARED_BEFORE_2474') == 1, texts.count('CLEARED_BEFORE_2474')
assert 'Send again' in texts and 'Remove' in texts, texts
CLEAR_ACTIONS
    cp "$EVIDENCE/current.xml" "$EVIDENCE/00-clear-before-unsent.xml"
    clear_provider_event clear-transcript
    clear_screen CLEARED_READY_2474
    wait_for_absence CLEARED_BEFORE_2474
    wait_for_absence 'Send again'
    shot clear-after
    cp "$EVIDENCE/current.xml" "$EVIDENCE/00-clear-after.xml"
    clear_store_state after | tee "$EVIDENCE/clear-store-after.json"
    fill 'Message verify-session' AFTER_CLEAR_2474
    tap_desc 'Send prompt'
    clear_screen AFTER_CLEAR_2474
    adb shell input keyevent KEYCODE_BACK
    wait_for_text Inbox
    tap_text verify-session
    clear_screen CLEARED_READY_2474
    clear_screen AFTER_CLEAR_2474
    wait_for_absence CLEARED_BEFORE_2474
    shot clear-reopened
    dump_ui
    python3 - "$EVIDENCE/current.xml" <<'CLEAR_REOPENED'
import sys
import xml.etree.ElementTree as ET
root = ET.parse(sys.argv[1]).getroot()
texts = [node.get('text') for node in root.iter('node')]
assert texts.count('AFTER_CLEAR_2474') == 1, texts.count('AFTER_CLEAR_2474')
assert 'CLEARED_BEFORE_2474' not in texts, 'the cleared message came back after reopening'
assert 'Send again' not in texts and 'Remove' not in texts, texts
CLEAR_REOPENED
    cp "$EVIDENCE/current.xml" "$EVIDENCE/00-clear-reopened.xml"
    clear_store_state final | tee "$EVIDENCE/clear-store-final.json"
    python3 - "$EVIDENCE" <<'CLEAR_RESULT'
import json, sys
from pathlib import Path
root = Path(sys.argv[1])
after = json.loads(root.joinpath('clear-store-after.json').read_text())
final = json.loads(root.joinpath('clear-store-final.json').read_text())
assert after['CLEARED_BEFORE_2474'] in ('cancelled', 'failed'), after
assert final['CLEARED_BEFORE_2474'] in ('cancelled', 'failed'), final
assert final['AFTER_CLEAR_2474'] in ('queued', 'sent'), final
result = dict(before='CLEARED_BEFORE_2474', after='AFTER_CLEAR_2474', store_after=after, store_final=final)
root.joinpath('00-clear-state.json').write_text(json.dumps(result, indent=2) + '\n')
root.joinpath('clear-result.json').write_text(json.dumps(result, indent=2) + '\n')
print('CLEAR_JOURNEY_RESULT', json.dumps(result))
CLEAR_RESULT
    exit 0
fi
if [[ "$feature" == owner-skills.md ]]; then
    wait_for_text VERIFY_READY_528
    sudo -u verifyssh tmux display-message -p -t verify-session '#{session_path}' > "$EVIDENCE/owner-session-path.txt"
    grep -Fx '/home/skillowner/chat-work' "$EVIDENCE/owner-session-path.txt"
    sudo cat /home/verifyssh/receipts.txt > "$EVIDENCE/owner-receipts-before.txt" 2>/dev/null || true
    if grep -F '/owner-note' "$EVIDENCE/owner-receipts-before.txt"; then
        printf 'OWNER_SKILL_ALREADY_SENT\n' >&2
        exit 1
    fi
    shot owner-reader
    tap_node editor ''
    adb shell input keycombination 113 29
    adb shell input text /
    wait_for_text '/owner-note'
    wait_for_absence '/login-note'
    shot owner-skill-list
    tap_text '/owner-note'
    shot owner-skill-inserted
    python3 - "$EVIDENCE" <<'OWNER'
import sys
import xml.etree.ElementTree as ET
from pathlib import Path
root = Path(sys.argv[1])
package = 'dev.multiprompt.companion.debug'
def keep(source, dest):
    tree = ET.parse(source).getroot()
    out = ET.Element('hierarchy')
    for node in tree.iter('node'):
        text = node.get('text') or ''
        if '/owner-note' in text or '/login-note' in text or 'Owner account skill' in text or 'Login account skill' in text:
            copy = ET.SubElement(out, 'node')
            for key in ('text', 'class', 'package', 'content-desc'):
                if node.get(key):
                    copy.set(key, node.get(key))
    ET.ElementTree(out).write(dest, encoding='unicode')
listed_path = next(root.glob('*-owner-skill-list.xml'))
listed = ET.parse(listed_path).getroot()
texts = [node.get('text') or '' for node in listed.iter('node')]
assert any('/owner-note' in text for text in texts), texts
assert not any('/login-note' in text for text in texts), texts
assert not any('BODY_MUST_NOT_BE_INJECTED' in text for text in texts), texts
inserted_path = next(root.glob('*-owner-skill-inserted.xml'))
inserted = ET.parse(inserted_path).getroot()
fields = [node for node in inserted.iter('node') if node.get('class') == 'android.widget.EditText' and node.get('package') == package]
assert len(fields) == 1 and fields[0].get('text') == '/owner-note ', fields
keep(listed_path, root / 'owner-skill-list.xml')
keep(inserted_path, root / 'owner-skill-inserted.xml')
print('OWNER_SKILL_LIST_VISIBLE')
OWNER
    adb shell input text kept
    tap_desc 'Send prompt'
    wait_receipt 'VERIFY_RECEIVED:/owner-note kept'
    sudo cat /home/verifyssh/receipts.txt > "$EVIDENCE/owner-receipts.txt"
    grep -Fx 'VERIFY_RECEIVED:/owner-note kept' "$EVIDENCE/owner-receipts.txt"
    if grep -F '/login-note' "$EVIDENCE/owner-receipts.txt"; then
        printf 'LOGIN_SKILL_LEAKED\n' >&2
        exit 1
    fi
    sudo cat /home/verifyssh/sudo.log > "$EVIDENCE/owner-sudo.txt"
    grep -F 'USER=skillowner ; COMMAND=/usr/bin/python3' "$EVIDENCE/owner-sudo.txt"
    grep -F 'native-skills' "$EVIDENCE/owner-sudo.txt"
    sudo grep 'Accepted publickey for verifyssh' "$FIXTURE/sshd.log" > "$EVIDENCE/owner-ssh-auth.txt"
    printf 'OWNER_ACCOUNT_SKILLS_PROVEN\n' | tee "$EVIDENCE/owner-result.txt"
    exit 0
fi
if [[ "$feature" == send-blocked.md ]]; then
    wait_for_text 'Ready for queued messages.'
    blocked_event() { sudo -u verifyssh env GITHUB_ACTIONS="$GITHUB_ACTIONS" HOME=/home/verifyssh python3 /home/verifyssh/queued-console.py "$1"; }
    blocked_store() {
        sudo -u verifyssh env HOME=/home/verifyssh python3 - <<'BLOCKED_STORE'
import importlib.util
import json
import sqlite3
spec = importlib.util.spec_from_file_location('blocked_reader', '/home/verifyssh/queue-reader.py')
reader = importlib.util.module_from_spec(spec)
spec.loader.exec_module(reader)
with sqlite3.connect(reader.message_store_path()) as db:
    rows = db.execute("SELECT state,receipt,created FROM shared_messages WHERE provider='claude' AND text='BLOCKED_BY_HOOK_266' ORDER BY position").fetchall()
state, receipt, created = rows[-1] if rows else (None, None, None)
reason = json.loads(receipt).get('reason') if isinstance(receipt, str) and receipt.startswith('{') else None
print(json.dumps(dict(rows=len(rows), state=state, receipt=receipt, reason=reason, created=created), indent=2))
BLOCKED_STORE
    }
    blocked_screen() {
        local attempt
        for attempt in {1..30}; do
            dump_ui
            if python3 "$scripts/ui.py" "$EVIDENCE/current.xml" contains "$1"; then return; fi
            sleep 1
        done
        printf 'Timed out waiting for %s\n' "$1" >&2
        return 1
    }
    fill 'Message verify-session' BLOCKED_BY_HOOK_266
    shot blocked-draft
    tap_desc 'Send prompt'
    blocked_screen BLOCKED_BY_HOOK_266
    if python3 "$scripts/ui.py" "$EVIDENCE/current.xml" contains 'Not sent'; then
        printf 'BLOCKED_PROMPT_SHOWED_NOT_SENT_WITHOUT_A_BLOCK\n' >&2
        exit 1
    fi
    blocked_event clear-draft
    wait_receipt 'VERIFY_RECEIVED:BLOCKED_BY_HOOK_266'
    blocked_screen BLOCKED_BY_HOOK_266
    if python3 "$scripts/ui.py" "$EVIDENCE/current.xml" contains 'Not sent'; then
        printf 'BLOCKED_PROMPT_SHOWED_NOT_SENT_WITHOUT_A_BLOCK\n' >&2
        exit 1
    fi
    blocked_store | tee "$EVIDENCE/send-blocked-before.json"
    shot blocked-quoted
    blocked_event block:BLOCKED_BY_HOOK_266 | tee "$EVIDENCE/send-blocked-event.txt"
    blocked_at=$(sudo cat /home/verifyssh/blocked-at.txt)
    blocked_limit=8
    if [[ "${BREAK_IT_MODE:-}" == true ]]; then blocked_limit=60; fi
    blocked_deadline=$((SECONDS + blocked_limit))
    detected=
    while (( SECONDS < blocked_deadline )); do
        dump_ui
        if python3 "$scripts/ui.py" "$EVIDENCE/current.xml" contains 'Not sent'; then
            detected=$(date +%s%N)
            break
        fi
        sleep 1
    done
    if [[ -z "$detected" ]]; then
        printf 'BLOCKED_PROMPT_NOT_SENT_TOO_SLOW: the label did not appear within %s seconds of the hook block\n' "$blocked_limit" >&2
        shot blocked-not-sent-missing
        exit 1
    fi
    shot blocked-not-sent
    cp "$EVIDENCE/current.xml" "$EVIDENCE/send-blocked-not-sent.xml"
    python3 - "$EVIDENCE/send-blocked-not-sent.xml" <<'BLOCKED_UI'
import sys
import xml.etree.ElementTree as ET
texts = [node.get('text') for node in ET.parse(sys.argv[1]).getroot().iter('node')]
assert texts.count('BLOCKED_BY_HOOK_266') == 1, texts.count('BLOCKED_BY_HOOK_266')
assert texts.count('Not sent') == 1, texts.count('Not sent')
assert 'Chat blocked this message, nothing was sent' in texts, texts
BLOCKED_UI
    blocked_store | tee "$EVIDENCE/send-blocked-store.json"
    sudo cat /home/verifyssh/blocked-at.txt > "$EVIDENCE/send-blocked-host.txt"
    sudo cat /home/verifyssh/receipts.txt > "$EVIDENCE/send-blocked-receipts.txt"
    python3 - "$EVIDENCE" "$blocked_at" "$detected" "$blocked_limit" <<'BLOCKED_TIMING'
import json
import sys
from pathlib import Path
root = Path(sys.argv[1])
blocked_at, detected, limit = float(sys.argv[2]), float(sys.argv[3]), int(sys.argv[4])
elapsed = round(detected / 1e6 - blocked_at * 1000)
before = json.loads(root.joinpath('send-blocked-before.json').read_text())
after = json.loads(root.joinpath('send-blocked-store.json').read_text())
assert before['rows'] == 1 and before['state'] == 'sent' and not before['receipt'], before
assert after['rows'] == 1 and after['state'] == 'failed', after
assert after['reason'] == 'blocked_by_hook', after
assert 0 <= elapsed <= limit * 1000, 'BLOCKED_PROMPT_NOT_SENT_TOO_SLOW: %s ms exceeds %s ms' % (elapsed, limit * 1000)
result = dict(prompt='BLOCKED_BY_HOOK_266', blocked_at=blocked_at, visible_at_ms=round(detected / 1e6), elapsed_ms=elapsed,
              limit_ms=limit * 1000, waiting_limit_ms=600000, store_before=before['state'], store_after=after['state'],
              reason=after['reason'], receipt=after['receipt'])
root.joinpath('send-blocked-state.json').write_text(json.dumps(result, indent=2) + '\n')
print('SEND_BLOCKED_TIMING', json.dumps(result))
BLOCKED_TIMING
    adb shell input keyevent KEYCODE_BACK
    wait_for_text Inbox
    tap_text verify-session
    blocked_screen 'Ready for queued messages.'
    blocked_screen BLOCKED_BY_HOOK_266
    blocked_screen 'Not sent'
    shot blocked-reopened
    dump_ui
    python3 - "$EVIDENCE/current.xml" <<'BLOCKED_REOPENED'
import sys
import xml.etree.ElementTree as ET
texts = [node.get('text') for node in ET.parse(sys.argv[1]).getroot().iter('node')]
assert texts.count('BLOCKED_BY_HOOK_266') == 1, texts.count('BLOCKED_BY_HOOK_266')
assert texts.count('Not sent') == 1, texts.count('Not sent')
assert 'Chat blocked this message, nothing was sent' in texts, texts
BLOCKED_REOPENED
    cp "$EVIDENCE/current.xml" "$EVIDENCE/send-blocked-reopened.xml"
    printf 'FEATURE VERIFIED: %s\n' "$feature"
    exit 0
fi
if [[ "$feature" == native-skills.md ]]; then
    set_composer() {
        tap_node editor ''
        adb shell input keycombination 113 29
        adb shell input text "$1"
    }
    set_composer /
    if ! wait_for_text '/review-native'; then
        printf 'NATIVE_SLASH_PICKER_MISSING\n' >&2
        exit 1
    fi
    wait_for_text '/personal-note'
    wait_for_text '/qa:verify-native'
    wait_for_absence '/late-native'
    if select_node contains '/hidden-native' >/dev/null 2>&1; then exit 1; fi
    shot native-slash-list
    adb shell input text rev
    wait_for_text '/review-native'
    wait_for_absence '/personal-note'
    shot native-filtered
    tap_text '/review-native'
    shot native-inserted
    adb shell input text investigation
    tap_desc 'Send prompt'
    wait_receipt 'VERIFY_RECEIVED:/review-native investigation'
    set_composer 'draft%sstays'
    tap_desc Attach
    wait_for_text Skill
    wait_for_text Model
    wait_for_text Effort
    wait_for_text 'Add image'
    shot native-plus-menu
    tap_text Skill
    wait_for_text '/review-native'
    wait_for_text '/qa:verify-native'
    wait_for_text '/late-native'
    shot native-plus-same-list
    tap_text '/qa:verify-native'
    shot native-plugin-inserted
    tap_desc 'Send prompt'
    wait_receipt 'VERIFY_RECEIVED:/qa:verify-native draft stays'
    set_composer 'keep%sthis%sdraft'
    tap_desc Attach
    tap_text Model
    wait_for_text Haiku
    wait_for_absence 'Add image'
    shot native-model-menu
    tap_text Sonnet
    wait_receipt 'VERIFY_RECEIVED:/model sonnet'
    tap_desc Attach
    tap_text Effort
    wait_for_text Medium
    shot native-effort-menu
    tap_text High
    wait_receipt 'VERIFY_RECEIVED:/effort high'
    tap_desc Attach
    wait_for_text 'Sonnet ›'
    wait_for_text 'High ›'
    tap_text Effort
    wait_for_text '✓'
    shot native-model-effort-observed
    tap_text Effort
    source "$scripts/native-menu-drive.sh"
    tap_desc Attach
    tap_text 'Add image'
    wait_for_text 'Screencast2 uploads'
    fill 'Screencast2 upload key' fixture-only-no-upload
    tap_text 'Save and choose image'
    wait_for_text Photos
    shot native-image-picker
    adb shell input keyevent KEYCODE_BACK
    wait_for_text 'keep this draft'
    shot native-draft-preserved
    sudo cat /home/verifyssh/receipts.txt > "$EVIDENCE/native-receipts.txt"
    sudo -u verifyssh tmux capture-pane -pt verify-session > "$EVIDENCE/native-tmux-final.txt"
    sudo cat /home/verifyssh/.claude/projects/-home-verifyssh-native-skills-work/a1b2c3d4-1009-4000-8000-000000001009.jsonl > "$EVIDENCE/native-transcript.jsonl"
    python3 - "$EVIDENCE" <<'NATIVE'
import json
from pathlib import Path
import sys
import xml.etree.ElementTree as ET
root = Path(sys.argv[1])
import re
rows = [row for row in (root / 'native-receipts.txt').read_text().splitlines() if not re.fullmatch(r'VERIFY_RECEIVED:\[mp:[0-9a-f]{16}\]', row)]
expected = ['VERIFY_RECEIVED:/review-native investigation', 'VERIFY_RECEIVED:/qa:verify-native draft stays', 'VERIFY_RECEIVED:/model sonnet', 'VERIFY_RECEIVED:/effort high']
expected += (root / 'native-menu-commands.txt').read_text().splitlines()
assert len(expected) == 20, expected
assert rows == expected, (rows, expected)
assert 'Sonnet 5.5 high' in (root / 'native-tmux-final.txt').read_text()
assert 'BODY_MUST_NOT_BE_INJECTED' not in (root / 'native-transcript.jsonl').read_text()
for label, required in [('native-inserted', '/review-native '), ('native-plugin-inserted', '/qa:verify-native draft stays'), ('native-draft-preserved', 'keep this draft')]:
    xml = ET.parse(next(root.glob('*-' + label + '.xml'))).getroot()
    fields = [n for n in xml.iter('node') if n.get('class') == 'android.widget.EditText' and n.get('package') == 'dev.multiprompt.companion.debug']
    assert len(fields) == 1 and fields[0].get('text') == required, (label, fields)
(root / 'native-result.json').write_text(json.dumps(dict(status='passed', slash=True, filtered=True, plus_same_list=True, fresh_native_skills=True, native_only=True, model='Sonnet 5.5', effort='high', draft_preserved=True, image_picker=True, upload_exercised=False), indent=2))
print('NATIVE_SKILLS_MODEL_EFFORT_PROVEN')
NATIVE
    exit 0
fi
if [[ "$feature" == chat-resync.md ]]; then
    resync_event() {
        sudo -u verifyssh env GITHUB_ACTIONS=true python3 /home/verifyssh/resync-console.py event "$1"
    }
    resync_reader() {
        wait_for_text 'FIRST REPLY'
        shot "resync-reader-$1"
    }
    unzip -p "$VERIFY_APK" assets/chat_history_reader.py | sha256sum > "$EVIDENCE/embedded-reader-sha256.txt"
    cp tools/vendor/chat-reader/SHA256SUMS "$EVIDENCE/canonical-corpus-sha256.txt"
    resync_event before > "$EVIDENCE/resync-server-before.json"
    resync_reader before
    fill 'Message verify-session' 'draft%sstays%shere'
    shot resync-draft-before
    python3 "$scripts/resync-console.py" draft "$EVIDENCE/current.xml" "$EVIDENCE/resync-draft-before.bin"
    tap_desc 'Session actions'
    wait_for_text 'Reset this chat'
    shot resync-menu
    resync_event accept > "$EVIDENCE/resync-receipt-event.json"
    tap_text 'Reset this chat'
    toast_shots=()
    for attempt in {1..8}; do
        adb exec-out screencap -p > "$EVIDENCE/toast-$attempt.png"
        toast_shots+=("$EVIDENCE/toast-$attempt.png")
    done
    sleep 5
    adb exec-out screencap -p > "$EVIDENCE/toast-settled.png"
    settled=false
    for attempt in {1..30}; do
        if resync_event after > "$EVIDENCE/resync-server-after.json" 2> "$EVIDENCE/resync-server-error.txt"; then
            settled=true
            break
        fi
        sleep 1
    done
    if [[ "$settled" != true ]]; then
        cat "$EVIDENCE/resync-server-after.json" "$EVIDENCE/resync-server-error.txt" >&2
        exit 1
    fi
    python3 "$scripts/toast.py" "$EVIDENCE/toast-settled.png" "${toast_shots[@]}" | tee "$EVIDENCE/toast-result.txt"
    resync_reader after
    shot resync-draft-after
    python3 "$scripts/resync-console.py" draft "$EVIDENCE/current.xml" "$EVIDENCE/resync-draft-after.bin"
    cmp "$EVIDENCE/resync-draft-before.bin" "$EVIDENCE/resync-draft-after.bin"
    tap_desc 'Session actions'
    wait_for_text 'Reset this chat'
    tap_text 'Reset this chat'
    sleep 5
    resync_reader repeat
    shot resync-draft-repeat
    python3 "$scripts/resync-console.py" draft "$EVIDENCE/current.xml" "$EVIDENCE/resync-draft-repeat.bin"
    cmp "$EVIDENCE/resync-draft-before.bin" "$EVIDENCE/resync-draft-repeat.bin"
    resync_event repeat > "$EVIDENCE/resync-server-repeat.json"
    printf 'ANDROID_RECOVERY_TWO_ACCEPTED_TWO_PENDING_NO_SENDS\n' | tee "$EVIDENCE/resync-result.txt"
    exit 0
fi
if [[ "$feature" == chat-reactions.md ]]; then
    wait_for_text 'FIRST REPLY'
    wait_for_text 'SECOND REPLY'
    fill 'Message verify-session' 'draft%sstays%shere'
    shot reactions-before
    read -r reaction_x reaction_y <<< "$(python3 "$scripts/reactions.py" point "$EVIDENCE/current.xml")"
    adb shell input swipe "$reaction_x" "$reaction_y" "$reaction_x" "$reaction_y" 900
    shot reactions-menu
    if ! wait_for_text '👍'; then
        printf 'IGSH975_REACTIONS_MISSING\n' >&2
        exit 1
    fi
    wait_for_text '👎'
    wait_for_text '❤️'
    tap_text '👍'
    wait_for_absence 'Report'
    for attempt in {1..30}; do
        dump_ui
        if grep -F 'content-desc="Reactions: 👍"' "$EVIDENCE/current.xml" >/dev/null; then break; fi
        sleep 1
    done
    for attempt in {1..30}; do
        if sudo test -s /home/verifyssh/receipts.txt; then break; fi
        sleep 1
    done
    sleep 2
    shot reactions-badge
    python3 "$scripts/reactions.py" check "$EVIDENCE/current.xml" "$EVIDENCE/$(printf '%02d' "$step")-reactions-badge.png" badge "$EVIDENCE/reactions-result.json"
    sudo cat /home/verifyssh/receipts.txt > "$EVIDENCE/reaction-receipts.txt"
    python3 "$scripts/reactions.py" transport "$EVIDENCE/reaction-receipts.txt" "$EVIDENCE/reaction-transport.json"
    for attempt in {1..30}; do
        if sudo grep -F 'Reaction received.' /home/verifyssh/.claude/projects/-home-verifyssh-reaction-work/a1b2c3d4-0975-4000-8000-000000000975.jsonl >/dev/null; then break; fi
        sleep 1
    done
    relaunch_app
    tap_text verify-session
    wait_for_text 'FIRST REPLY'
    wait_for_text 'SECOND REPLY'
    for attempt in {1..30}; do
        dump_ui
        if grep -F 'content-desc="Reactions: 👍"' "$EVIDENCE/current.xml" >/dev/null; then break; fi
        sleep 1
    done
    shot reactions-restart
    python3 "$scripts/reactions.py" check "$EVIDENCE/current.xml" "$EVIDENCE/$(printf '%02d' "$step")-reactions-restart.png" restart "$EVIDENCE/reactions-result.json"
    sudo -u verifyssh python3 /home/verifyssh/reaction-console.py append-unmatched
    wait_for_text 'Unavailable reply'
    shot reactions-fallback
    python3 "$scripts/reactions.py" check "$EVIDENCE/current.xml" "$EVIDENCE/$(printf '%02d' "$step")-reactions-fallback.png" fallback "$EVIDENCE/reactions-result.json"
    sudo cat /home/verifyssh/receipts.txt > "$EVIDENCE/reaction-receipts.txt"
    python3 "$scripts/reactions.py" transport "$EVIDENCE/reaction-receipts.txt" "$EVIDENCE/reaction-transport.json"
    sudo cat /home/verifyssh/.claude/projects/-home-verifyssh-reaction-work/a1b2c3d4-0975-4000-8000-000000000975.jsonl > "$EVIDENCE/reaction-transcript.jsonl"
    sudo -u verifyssh python3 /home/verifyssh/reaction-console.py append-mixed
    wait_for_text 'My follow-up stays visible'
    for attempt in {1..20}; do
        if select_node contains 'Answer to the follow-up' >/dev/null 2>&1; then break; fi
        scroll_to_newest
        sleep 1
    done
    wait_for_text 'Answer to the follow-up'
    shot reactions-mixed
    python3 "$scripts/reactions.py" mixed "$EVIDENCE/current.xml" "$EVIDENCE/reactions-mixed-result.json"
    sudo cat /home/verifyssh/.claude/projects/-home-verifyssh-reaction-work/a1b2c3d4-0975-4000-8000-000000000975.jsonl > "$EVIDENCE/reaction-transcript.jsonl"
    printf 'ANDROID_REACTIONS_REAL_SSH_RESTART_PROVEN\n'
    exit 0
fi
if [[ "$feature" == session-reader.md ]]; then
    tap_desc 'Attach'
    wait_for_text 'Add image'
    wait_for_text 'Add file'
    shot attach-menu
    adb shell input keyevent KEYCODE_BACK
    wait_for_absence 'Add image'
    shot attach-closed
fi
if [[ "$feature" == terminal.md ]]; then
    adb shell settings put secure show_ime_with_hard_keyboard 1
    terminal_screen() {
        local path=${1:-}
        if [[ -z "$path" ]]; then
            dump_ui || return 1
            path="$EVIDENCE/current.xml"
        fi
        python3 "$scripts/ui.py" "$path" desc 'Back to the live view' >/dev/null 2>&1
    }
    open_shell_history() {
        adb shell input swipe 200 800 200 400 600
        wait_for_text 'SHELL_HISTORY_'
        select_node desc 'Jump to live'
    }
    reopen_terminal_history() {
        local attempt
        for attempt in {1..3}; do
            if terminal_screen; then return 0; fi
            tap_desc 'Session actions'
            tap_text 'Open live terminal'
            wait_for_text 'SSH · tmux attached' || continue
            if [[ "${keyboard_state:-closed}" == open ]]; then tap_desc 'Show keyboard'; fi
            open_shell_history
            if terminal_screen; then
                printf 'TERMINAL_HISTORY_REOPENED:%s\n' "$attempt" >> "$EVIDENCE/terminal-history-reopened.txt"
                return 0
            fi
        done
        printf 'TERMINAL_SCREEN_LOST: the live terminal is gone and could not be reopened; the scrollback proof never ran on the terminal\n' >&2
        return 1
    }
    tap_desc 'Session actions'
    tap_text 'Open live terminal'
    wait_for_text 'SSH · tmux attached'
    sudo -u verifyssh tmux list-clients -F '#{client_name} #{client_session}' > "$EVIDENCE/tmux-clients.txt"
    grep -F verify-session "$EVIDENCE/tmux-clients.txt"
    shot terminal-attached
    for key in Esc Tab Ctrl Alt; do
        select_node desc "$key key"
    done
    sudo -u verifyssh tmux capture-pane -p -S - -t verify-session > "$EVIDENCE/shell-history-before.txt"
    grep -Fx SHELL_HISTORY_0001 "$EVIDENCE/shell-history-before.txt"
    grep -Fx SHELL_HISTORY_0500 "$EVIDENCE/shell-history-before.txt"
    for keyboard_state in open closed; do
        adb shell "screenrecord --time-limit 0 --bit-rate 1000000 /sdcard/shell-scroll-$keyboard_state.mp4 & echo \$! > /sdcard/shell-scroll-$keyboard_state.pid; wait" &
        recording_pid=$!
        tap_desc 'Show keyboard'
        if [[ "$keyboard_state" == closed ]]; then
            adb shell input keyevent KEYCODE_BACK
            adb shell dumpsys input_method > "$EVIDENCE/keyboard-closed.txt"
            grep -F 'mInputShown=false' "$EVIDENCE/keyboard-closed.txt"
        else
            adb shell dumpsys input_method > "$EVIDENCE/keyboard-before.txt"
            grep -F 'mInputShown=true' "$EVIDENCE/keyboard-before.txt"
        fi
        open_shell_history
        if [[ "$keyboard_state" == open ]]; then
            adb shell dumpsys input_method > "$EVIDENCE/keyboard-history.txt"
            grep -F 'mInputShown=true' "$EVIDENCE/keyboard-history.txt"
        fi
        for attempt in {1..100}; do
            dump_ui
            if ! terminal_screen "$EVIDENCE/current.xml"; then
                reopen_terminal_history
                continue
            fi
            if python3 "$scripts/ui.py" "$EVIDENCE/current.xml" contains SHELL_HISTORY_0001 >/dev/null 2>&1; then break; fi
            read -r x1 y1 x2 y2 < <(python3 "$scripts/ui.py" "$EVIDENCE/current.xml" scroll-back "")
            for swipe in 1 2 3; do
                adb shell input swipe "$x1" "$y1" "$x2" "$y2" 400
                sleep 1
            done
        done
        wait_for_text SHELL_HISTORY_0001
        shot "shell-first-$keyboard_state"
        marker="SHELL_NEW_${keyboard_state^^}"
        sudo -u verifyssh tmux send-keys -l -t verify-session "$marker"
        sudo -u verifyssh tmux send-keys -t verify-session Enter
        wait_receipt "$marker"
        sudo -u verifyssh tmux capture-pane -p -S - -t verify-session > "$EVIDENCE/shell-history-after-$keyboard_state.txt"
        grep -Fx "$marker" "$EVIDENCE/shell-history-after-$keyboard_state.txt"
        shot "shell-anchored-$keyboard_state"
        python3 "$scripts/ui.py" "$EVIDENCE/current.xml" contains SHELL_HISTORY_0001
        python3 "$scripts/ui.py" "$EVIDENCE/current.xml" absent "$marker"
        tap_desc 'Jump to live'
        dump_ui
        if python3 "$scripts/ui.py" "$EVIDENCE/current.xml" desc 'Jump to live' >/dev/null 2>&1; then exit 1; fi
        shot "shell-live-$keyboard_state"
        scroll_device=$(adb shell cat "/sdcard/shell-scroll-$keyboard_state.pid" | tr -d '\r')
        [[ "$scroll_device" =~ ^[0-9]+$ ]]
        reap_recorder "$recording_pid" "$scroll_device"
        recording_pid=
        adb pull "/sdcard/shell-scroll-$keyboard_state.mp4" "$EVIDENCE/shell-scroll-$keyboard_state.mp4"
    done
    printf 'SHELL_SCROLL_500_KEYBOARD_ANCHOR_LIVE_OK\n' | tee "$EVIDENCE/shell-scroll-result.txt"
    sudo -u verifyssh tmux respawn-pane -k -t verify-session 'env PS1="VERIFY_SHELL> " HISTFILE=/dev/null bash --noprofile --norc -i'
    python3 "$scripts/mpa" terminal --step ready --evidence "$EVIDENCE"
    tap_node terminal ''
    adb shell input text 'echo%sTYPED_\$\(\(40+2\)\)'
    adb shell input keyevent 66
    python3 "$scripts/mpa" terminal --step typed --evidence "$EVIDENCE"
    shot shell-input-typed
    adb shell input text 'sleep%s300'
    adb shell input keyevent 66
    sleep 2
    python3 "$scripts/mpa" terminal --step sleep --evidence "$EVIDENCE"
    shot shell-input-sleep
    tap_node desc 'Ctrl key' once
    adb shell input text c
    python3 "$scripts/mpa" terminal --step interrupt --evidence "$EVIDENCE"
    shot shell-input-interrupt
    dump_ui
    read -r x1 y1 x2 y2 < <(python3 "$scripts/ui.py" "$EVIDENCE/current.xml" key-row 'Ctrl key')
    for attempt in {1..4}; do
        if select_node desc 'Up key' >/dev/null 2>&1; then break; fi
        adb shell input swipe "$x2" "$y2" "$x1" "$y1" 400
    done
    tap_node desc 'Up key' once
    tap_node desc 'Up key' once
    adb shell input keyevent 66
    python3 "$scripts/mpa" terminal --step history --evidence "$EVIDENCE"
    shot shell-input-history
    dump_ui
    read -r x1 y1 x2 y2 < <(python3 "$scripts/ui.py" "$EVIDENCE/current.xml" key-row 'Up key')
    for attempt in {1..4}; do
        if select_node desc 'Tab key' >/dev/null 2>&1; then break; fi
        adb shell input swipe "$x1" "$y1" "$x2" "$y2" 400
    done
    touch /tmp/verify_tabfile_unique.txt
    adb shell input text 'ls%s/tmp/verify_tabf'
    tap_node desc 'Tab key' once
    adb shell input keyevent 66
    python3 "$scripts/mpa" terminal --step tab --evidence "$EVIDENCE"
    shot shell-input-tab
    exit 0
fi
send_timing() {
    local xml=$1 log=$2 sent=$3 marks
    marks=$(sed -nE 's/.*SendTiming.*: ([a-z_]+) \+([0-9]+)ms.*/\1=\2ms/p' "$log")
    printf 'SEND_TIMING %s\n' "$(printf '%s\n' "$marks" | tr '\n' ' ')"
    grep -q '^message_added=' <<< "$marks"
    grep -q '^box_cleared_frame=' <<< "$marks"
    python3 "$scripts/mpa" proof --name send-tap --xml "$xml" --require-text "$sent" >/dev/null
    python3 "$scripts/mpa" read --xml "$xml" --select editor-value --value composer | jq -e '.matches == 1 and .node.text == ""'
    printf 'SEND_BEFORE_TRANSPORT_OK\n'
}
sudo -u verifyssh mkdir -p /home/verifyssh/.local/state/multiprompt
sudo -u verifyssh python3 -c 'import json,time; json.dump({"verify-session":{"started_at":int(time.time())-120,"est_seconds":240}},open("/home/verifyssh/.local/state/multiprompt/eta-open.json","w"))'
tap_desc 'Session actions'
wait_for_text 'Enter / approve'
dump_ui
python3 "$scripts/ui.py" "$EVIDENCE/current.xml" lacks 'ETA '
adb shell input keyevent KEYCODE_BACK
shot eta-idle
python3 "$scripts/no-chat-bar.py" "$EVIDENCE/current.xml" "$EVIDENCE/$(printf '%02d' "$step")-eta-idle.png" idle
sudo -u verifyssh tee /home/verifyssh/send-delay.sh >/dev/null <<'DELAY'
#!/usr/bin/env bash
printf '%s start %s\n' "$(date +%T.%N)" "${SSH_ORIGINAL_COMMAND:0:90}" >> /home/verifyssh/commands.log
case "$SSH_ORIGINAL_COMMAND" in
    *mp_buffer=*) timeout 60s bash -c 'until test -f /home/verifyssh/send-release; do sleep 1; done' || exit 1 ;;
esac
bash -c "$SSH_ORIGINAL_COMMAND"
code=$?
printf '%s exit %s %s\n' "$(date +%T.%N)" "$code" "${SSH_ORIGINAL_COMMAND:0:60}" >> /home/verifyssh/commands.log
exit "$code"
DELAY
sudo chmod 755 /home/verifyssh/send-delay.sh
sudo -u verifyssh rm -f /home/verifyssh/send-release
sudo sed -i 's|^|command="/home/verifyssh/send-delay.sh" |' /home/verifyssh/.ssh/authorized_keys
fill 'Message verify-session' VERIFY_SENT_528
shot send-draft
tap_desc 'Send prompt'
timeout 15s adb logcat -s SendTiming:I -e box_cleared_frame -m 1 > "$EVIDENCE/cleared-frame-receipt.txt"
shot eta-sending
python3 "$scripts/no-chat-bar.py" "$EVIDENCE/current.xml" "$EVIDENCE/$(printf '%02d' "$step")-eta-sending.png" sending
timeout 15s adb logcat -d -s SendTiming:I > "$EVIDENCE/send-timing.txt"
send_timing "$EVIDENCE/current.xml" "$EVIDENCE/send-timing.txt" VERIFY_SENT_528
sudo -u verifyssh touch /home/verifyssh/send-release
wait_receipt 'VERIFY_RECEIVED:VERIFY_SENT_528'
wait_for_text 'VERIFY_RECEIVED:VERIFY_SENT_528'
shot send-result
if [[ "$feature" == session-reader.md ]]; then python3 tools/reader-ownership/receipts.py ui "$EVIDENCE/$(printf %02d "$step")-send-result.xml" VERIFY_RECEIVED:VERIFY_SENT_528 --append "$EVIDENCE/reader-ui.json"; fi
tap_desc 'Session actions'
shot enter-action
tap_text 'Enter / approve'
wait_receipt VERIFY_ENTER_528
wait_for_text VERIFY_ENTER_528
shot enter-result
if [[ "$feature" == session-reader.md ]]; then python3 tools/reader-ownership/receipts.py ui "$EVIDENCE/$(printf %02d "$step")-enter-result.xml" VERIFY_ENTER_528 --append "$EVIDENCE/reader-ui.json"; fi
tap_desc 'Session actions'
shot interrupt-action
tap_text 'Interrupt session'
wait_receipt VERIFY_INTERRUPTED_528
wait_for_text VERIFY_INTERRUPTED_528
shot interrupt-result
if [[ "$feature" == session-reader.md ]]; then python3 tools/reader-ownership/receipts.py ui "$EVIDENCE/$(printf %02d "$step")-interrupt-result.xml" VERIFY_INTERRUPTED_528 --append "$EVIDENCE/reader-ui.json"; fi
sudo cat /home/verifyssh/receipts.txt > "$EVIDENCE/receipts.txt"
sudo -u verifyssh tmux capture-pane -pt verify-session > "$EVIDENCE/tmux-final.txt"
grep -Fx VERIFY_INTERRUPTED_528 "$EVIDENCE/receipts.txt"
printf 'FEATURE VERIFIED: %s\n' "$feature"
