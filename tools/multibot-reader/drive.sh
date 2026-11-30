#!/usr/bin/env bash
set -euo pipefail

tap_desc 'Session list actions'
tap_text Settings
tap_text Hosts
tap_text Verify
wait_for_text 'Edit VPS'
tap_text 'Multibot daemon'
shot multibot-backend
tap_text 'Save and connect'
tap_desc Back
wait_for_text Inbox
tap_text All
wait_for_text 'Android antigravity'
shot multibot-directory
tap_text 'Android antigravity'
wait_for_text NEWEST_ANDROID_215_antigravity
shot multibot-newest
python3 "$scripts/mpa" proof --name multibot-newest --require-text NEWEST_ANDROID_215_antigravity --require-text 'Read-only Multibot chat'
sudo -u verifyssh python3 /home/verifyssh/.multibot/fixture.py append antigravity live LIVE_ANDROID_215
wait_for_text LIVE_ANDROID_215
shot multibot-live
python3 "$scripts/mpa" proof --name multibot-live --require-text LIVE_ANDROID_215
fill 'Message Android antigravity' BLOCKED_ANDROID_215
tap_desc 'Send prompt'
wait_for_text 'Sending on Multibot hosts is coming next; read-only in this release'
shot multibot-read-only
adb shell input keyevent KEYCODE_HOME
sudo -u verifyssh python3 /home/verifyssh/.multibot/fixture.py append antigravity background BACKGROUND_ANDROID_215
adb shell am start -W -n "$package/dev.multiprompt.companion.MainActivity"
wait_for_text BACKGROUND_ANDROID_215
shot multibot-resumed
tap_desc 'Session actions'
tap_text 'Search in chat'
fill 'Search this chat' 'History%s40'
wait_for_text 'History 40'
shot multibot-older-boundary
fill 'History 40' OLDER_ANDROID_215
wait_for_text OLDER_ANDROID_215
shot multibot-older
python3 "$scripts/mpa" proof --name multibot-older --require-text OLDER_ANDROID_215
tap_desc 'Close search'
tap_desc Back
wait_for_text Inbox
tap_text 'Android claude'
wait_for_text NEWEST_ANDROID_215_claude
shot multibot-claude
tap_desc Back
wait_for_text Inbox
sudo cat /home/verifyssh/.multibot/android-requests.jsonl > "$EVIDENCE/multibot-requests.jsonl"
sudo -u verifyssh python3 /home/verifyssh/.multibot/fixture.py proof > "$EVIDENCE/multibot-host-proof.json"
printf 'MULTIBOT_READER_PROVEN\n' | tee "$EVIDENCE/multibot-result.txt"
