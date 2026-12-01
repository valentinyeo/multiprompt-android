#!/usr/bin/env bash
set -euo pipefail

fill_special() {
    local label="$1" value="$2" index character
    tap_node field "$label" || return
    select_node focused-field "$label" >/dev/null || return
    clear_field "$label" focus-proven || return
    for ((index=0; index<${#value}; index++)); do
        character=${value:index:1}
        if [[ "$character" == ' ' ]]; then
            adb shell input text '%s'
        elif [[ "$character" == '>' || "$character" == '$' ]]; then
            adb shell input text "\\${character}"
        else
            adb shell input text "$character"
        fi
    done
    dump_ui
    python3 "$scripts/ui.py" "$EVIDENCE/current.xml" field-value "$label" "$value"
    adb shell input keyevent KEYCODE_BACK
}

if ! select_node contains 'Android antigravity' >/dev/null 2>&1; then
    tap_desc 'Session list actions'
    tap_text Settings
    tap_text Hosts
    tap_text Verify
    wait_for_text 'Edit VPS'
    tap_text 'Multibot daemon'
    shot multibot-backend-switch
    tap_text 'Save and connect'
    wait_for_text Inbox
    tap_text All
fi
wait_for_text 'Android antigravity'
shot multibot-directory
python3 "$scripts/mpa" proof --name multibot-backend --require-text 'Android antigravity' --note MULTIBOT_BACKEND_AUTODETECTED
tap_text 'Android antigravity'
wait_for_text NEWEST_ANDROID_215_antigravity
shot multibot-newest
python3 "$scripts/mpa" proof --name multibot-newest --require-text NEWEST_ANDROID_215_antigravity --forbid-text 'Read-only Multibot chat'
sudo -u verifyssh python3 /home/verifyssh/.multibot/fixture.py append antigravity live LIVE_ANDROID_215
wait_for_text LIVE_ANDROID_215
shot multibot-live
python3 "$scripts/mpa" proof --name multibot-live --require-text LIVE_ANDROID_215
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
tap_desc 'Jump to newest'
fill 'Message Android antigravity' DAEMON_ANDROID_216
tap_desc 'Send prompt'
wait_for_text AGY_STUB_REPLY_1
shot multibot-reply
python3 "$scripts/mpa" proof --name multibot-reply --require-text DAEMON_ANDROID_216 --require-text AGY_STUB_REPLY_1
tap_desc 'Session actions'
tap_text 'Interrupt session'
wait_for_text 'no active hosted process for session'
shot multibot-interrupt
python3 "$scripts/mpa" proof --name multibot-interrupt --require-text 'no active hosted process for session'
sudo -u verifyssh python3 /home/verifyssh/.multibot/fixture.py archive android-antigravity
fill 'Message Android antigravity' ARCHIVE_ANDROID_216
tap_desc 'Send prompt'
wait_for_text 'Session is archived; unarchive it before sending'
shot multibot-archived
python3 "$scripts/mpa" proof --name multibot-archived --require-text 'Session is archived; unarchive it before sending' --require-text ARCHIVE_ANDROID_216
clear_field ARCHIVE_ANDROID_216
tap_desc Back
wait_for_text Inbox
tap_text 'Android claude'
wait_for_text NEWEST_ANDROID_215_claude
wait_for_absence 'Edited'
wait_for_absence 'tool call' lacks
shot multibot-tools-hidden
python3 "$scripts/mpa" proof --name multibot-tools-hidden --require-text NEWEST_ANDROID_215_claude --forbid-text Edited --forbid-text 'tool call'
tap_desc 'Session actions'
tap_text Display
tap_text 'Show tool calls'
wait_for_absence 'Show tool calls'
tap_node text-containing 'tool call'
tap_node text 'Edited'
wait_for_text TOOL_OUTPUT_218
wait_for_text '+added'
wait_for_text '-removed'
tap_node text-containing 'Tasks · 0 of 1 verified'
wait_for_text 'Verify Wave 4 todos'
shot multibot-tools
python3 "$scripts/mpa" proof --name multibot-tools --require-text 'Edited' --require-text 'config.json' --require-text TOOL_OUTPUT_218 --require-text='+added' --require-text='-removed' --require-text 'Verify Wave 4 todos'
tap_node text 'Edited'
tap_desc 'Session actions'
tap_text Display
tap_text 'Hide tool calls'
wait_for_absence 'Edited'
sudo rm -f /home/verifyssh/.multibot/claude-release /home/verifyssh/.multibot/claude-held
fill 'Message Android claude' FIRST_ANDROID_216
tap_desc 'Send prompt'
sudo -u verifyssh python3 /home/verifyssh/.multibot/fixture.py held > "$EVIDENCE/multibot-held.json"
wait_for_text NEWEST_ANDROID_215_claude
wait_for_text 'Queue another message...'
fill 'Queue another message...' QUEUED_ANDROID_216
tap_desc 'Send prompt'
wait_for_text 'Queued · 1'
wait_for_text QUEUED_ANDROID_216
shot multibot-queued
python3 "$scripts/mpa" proof --name multibot-queued --require-text NEWEST_ANDROID_215_claude --require-text 'Queued · 1' --require-text QUEUED_ANDROID_216 --require-desc 'Delete queued message'
tap_desc 'Delete queued message'
wait_for_absence QUEUED_ANDROID_216
sudo -u verifyssh python3 /home/verifyssh/.multibot/fixture.py cancelled > "$EVIDENCE/multibot-cancelled-host.json"
sudo -u verifyssh touch /home/verifyssh/.multibot/claude-release
wait_for_text CLAUDE_STUB_REPLY
shot multibot-cancelled
python3 "$scripts/mpa" proof --name multibot-cancelled --require-text FIRST_ANDROID_216 --require-text CLAUDE_STUB_REPLY --forbid-text QUEUED_ANDROID_216 --forbid-desc 'Delete queued message'
tap_desc Back
wait_for_text Inbox
tap_desc 'New session'
wait_for_text 'Use this folder'
fill 'Find a repo' multibot
wait_for_text 'multibot fixture 216'
tap_text 'multibot fixture 216'
wait_for_text 'Use this folder'
tap_text 'Use this folder'
wait_for_text Antigravity
shot multibot-harness
python3 "$scripts/mpa" proof --name multibot-harness --require-text Antigravity --forbid-text Hax --forbid-text Kimi
tap_text Antigravity
wait_for_text 'multibot fixture 216'
shot multibot-spawned
python3 "$scripts/mpa" proof --name multibot-spawned --require-text 'multibot fixture 216'
tap_desc Back
wait_for_text Inbox
tap_text 'Android claude'
wait_for_text NEWEST_ANDROID_215_claude
dump_ui
python3 "$scripts/ui.py" "$EVIDENCE/current.xml" desc 'Session actions' > /dev/null
python3 - "$EVIDENCE/current.xml" "$package" <<'CHATBAR'
import sys
import xml.etree.ElementTree as ET
nodes = list(ET.parse(sys.argv[1]).getroot().iter('node'))
package = sys.argv[2]
texts = [node.get('text') or '' for node in nodes if node.get('package') == package]
descriptions = [node.get('content-desc') or '' for node in nodes if node.get('package') == package]
assert texts.count('Android claude') == 1, texts.count('Android claude')
assert 'Session actions' in descriptions, descriptions
assert not any(description.startswith('Version ') for description in descriptions), descriptions
assert 'Workers (0)' not in texts and not any(text.startswith('Workers (') for text in texts), texts
print('reader title pill')
CHATBAR
fill 'Message Android claude' '/'
wait_for_text 'android-wave'
tap_text '/android-wave'
dump_ui
python3 "$scripts/ui.py" "$EVIDENCE/current.xml" field-value 'Message Android claude' '/android-wave '
shot multibot-command
clear_field 'Message Android claude'
fill 'Message Android claude' '/memory'
tap_desc 'Send prompt'
wait_for_text 'open the terminal to run it'
shot multibot-terminal-command
clear_field 'Message Android claude'
tap_desc 'Chat options'
wait_for_text 'Effort'
wait_for_text 'High'
tap_text 'High'
if ! select_node text Ask >/dev/null 2>&1; then
    adb shell input swipe 540 1400 540 400 300
    wait_for_text 'Ask'
fi
tap_text 'Ask'
tap_desc 'Close chat options'
fill 'Message Android claude' 'OPTIONS_ANDROID_217'
tap_desc 'Send prompt'
wait_for_text CLAUDE_STUB_OPTIONS_217
shot multibot-options
python3 "$scripts/mpa" proof --name multibot-options --require-text OPTIONS_ANDROID_217 --require-text CLAUDE_STUB_OPTIONS_217
fill_special 'Message Android claude' '> @multibot fixture 216 ignore this'
tap_desc 'Send prompt'
wait_for_text CLAUDE_STUB_QUOTED_217
shot multibot-mention-quoted
fill_special 'Message Android claude' 'Please update MENTION_ANDROID_217 @multibot fixture 216'
tap_desc 'Send prompt'
wait_for_text CLAUDE_STUB_MENTION_217
shot multibot-mention
tap_desc Back
wait_for_text Inbox
tap_text 'Android codex'
wait_for_text NEWEST_ANDROID_215_codex
fill_special 'Message Android codex' '$'
wait_for_text 'android-wave'
tap_text '$android-wave'
dump_ui
python3 "$scripts/ui.py" "$EVIDENCE/current.xml" field-value 'Message Android codex' '$android-wave '
shot multibot-skill
clear_field 'Message Android codex'
tap_desc 'Session actions'
if ! select_node text 'Switch AI' >/dev/null 2>&1; then
    adb shell input swipe 540 1400 540 400 300
    wait_for_text 'Switch AI'
fi
tap_text 'Switch AI'
wait_for_text Antigravity
tap_text Antigravity
wait_for_text 'Switched to Antigravity'
wait_for_text NEWEST_ANDROID_215_codex
shot multibot-switch

tap_desc Back
wait_for_text Inbox
tap_text 'Android claude'
tap_desc 'Session actions'
tap_text Rename
wait_for_text 'Rename session'
fill 'Name' 'Renamed%sWave%s4'
tap_text Rename
wait_for_text 'Renamed Wave 4'
shot multibot-renamed
python3 "$scripts/mpa" proof --name multibot-renamed --require-text 'Renamed Wave 4'
tap_desc 'Session actions'
tap_text Archive
tap_desc Back
wait_for_text Inbox
tap_text Inbox
tap_text Hibernated
wait_for_text 'Renamed Wave 4'
shot multibot-archive-bucket
tap_text 'Renamed Wave 4'
wait_for_text CLAUDE_STUB_MENTION_217
shot multibot-archive-history
python3 "$scripts/mpa" proof --name multibot-archive-history --require-text 'Renamed Wave 4' --require-text CLAUDE_STUB_MENTION_217
tap_desc 'Session actions'
tap_text Restore
tap_desc Back
wait_for_text Hibernated
tap_text Hibernated
tap_text Inbox
wait_for_text 'Renamed Wave 4'
shot multibot-restored
python3 "$scripts/mpa" proof --name multibot-restored --require-text Inbox --require-text 'Renamed Wave 4'

sudo cat /home/verifyssh/.multibot/android-requests.jsonl > "$EVIDENCE/multibot-requests.jsonl"
sudo -u verifyssh python3 /home/verifyssh/.multibot/fixture.py proof > "$EVIDENCE/multibot-host-proof.json"
printf 'MULTIBOT_READER_PROVEN\n' | tee "$EVIDENCE/multibot-result.txt"
