#!/usr/bin/env bash
control_state() {
    local name=$1 phase=$2 value=${3:-}
    shot "$name"
    python3 tools/control-journeys/ui.py \
        "$EVIDENCE/$(printf '%02d' "$step")-$name.xml" \
        "$EVIDENCE/$(printf '%02d' "$step")-$name.png" \
        "$phase" "$value" > "$EVIDENCE/$name.json"
    cat "$EVIDENCE/$name.json"
}
open_control_menu() {
    tap_desc 'Session actions'
    tap_text "$1"
}
tap_text verify-session
wait_for_text 'Message verify-session'
wait_for_text VERIFY_READY_528
if [[ "$feature" == bot-look.md ]]; then
    tap_desc 'Session actions'
    "$scripts/mpa" proof --name bot-look-absent --require-text Rename --forbid-text 'Bot look'
    shot bot-look-absent
    adb shell input keyevent KEYCODE_BACK
    wait_for_text 'Message verify-session'
    "$scripts/mpa" proof --name bot-look-reader --require-desc 'Session actions' --forbid-desc 'Robot verify-session'
    printf 'BOT_LOOK_REMOVED_ACTIONS_RETAINED\n' | tee "$EVIDENCE/bot-look-proof.txt"
    exit 0
fi
sudo cat /home/verifyssh/receipts.txt > "$EVIDENCE/reader-controls-before.txt"
! grep -F 'VERIFY_RECEIVED:/rename' "$EVIDENCE/reader-controls-before.txt"
open_control_menu Rename
wait_for_text 'Rename session'
fill Name VERIFY_CANCELLED_2653
control_state reader-controls-rename-draft rename-draft VERIFY_CANCELLED_2653
tap_text Cancel
wait_for_absence 'Rename session'
control_state reader-controls-rename-cancel reader verify-session
open_control_menu Rename
wait_for_text 'Rename session'
control_state reader-controls-rename-unchanged rename-draft verify-session
adb shell input keyevent KEYCODE_BACK
wait_for_absence 'Rename session'
control_state reader-controls-rename-dismiss reader verify-session
sudo cat /home/verifyssh/receipts.txt > "$EVIDENCE/reader-controls-cancelled.txt"
cmp "$EVIDENCE/reader-controls-before.txt" "$EVIDENCE/reader-controls-cancelled.txt"
open_control_menu Rename
wait_for_text 'Rename session'
fill Name VERIFY_RENAMED_2653
control_state reader-controls-rename-save-draft rename-draft VERIFY_RENAMED_2653
tap_text Rename
wait_for_absence 'Rename session'
wait_for_text VERIFY_RENAMED_2653
wait_receipt 'VERIFY_RECEIVED:/rename VERIFY_RENAMED_2653'
control_state reader-controls-renamed reader VERIFY_RENAMED_2653
sudo -u verifyssh tmux display-message -p -t '=verify-session:' '#{session_name}|#{window_name}' > "$EVIDENCE/reader-controls-window.txt"
grep -Fx 'verify-session|VERIFY_RENAMED_2653' "$EVIDENCE/reader-controls-window.txt"
sudo cat /home/verifyssh/receipts.txt > "$EVIDENCE/reader-controls-host.txt"
[[ $(grep -Fxc 'VERIFY_RECEIVED:/rename VERIFY_RENAMED_2653' "$EVIDENCE/reader-controls-host.txt") == 1 ]]
open_control_menu Display
wait_for_text 'Show terminal details'
control_state reader-controls-display display 'Show terminal details'
if select_node contains 'Sunlight mode off' >/dev/null 2>&1; then
    tap_text 'Sunlight mode off'
    wait_for_absence 'Use default font size'
    open_control_menu Display
    wait_for_text 'Sunlight mode on'
fi
tap_text 'Show terminal details'
wait_for_absence 'Use default font size'
control_state reader-controls-details reader VERIFY_RENAMED_2653
open_control_menu Display
wait_for_text 'Hide terminal details'
control_state reader-controls-details-on display 'Hide terminal details'
tap_text 'Hide terminal details'
wait_for_absence 'Use default font size'
open_control_menu Display
wait_for_text 'Show terminal details'
control_state reader-controls-details-off display 'Show terminal details'
tap_text 'Sunlight mode on'
wait_for_absence 'Use default font size'
control_state reader-controls-sunlight reader VERIFY_RENAMED_2653
open_control_menu Display
wait_for_text 'Sunlight mode off'
control_state reader-controls-sunlight-on display 'Sunlight mode off'
tap_text 'Sunlight mode off'
wait_for_absence 'Use default font size'
open_control_menu Display
wait_for_text 'Sunlight mode on'
control_state reader-controls-sunlight-off display 'Sunlight mode on'
adb shell input keyevent KEYCODE_BACK
printf 'READER_RENAME_DISPLAY_CONTROLS_OK\n' | tee "$EVIDENCE/reader-controls-proof.txt"
source "$scripts/reader-menu-drive.sh"
