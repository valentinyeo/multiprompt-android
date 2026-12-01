#!/usr/bin/env bash
wait_for_text 'Message verify-session'
shot reader-version
python3 - "$EVIDENCE" "$EXPECTED_VERSION" <<'PY'
import json
import sys
from pathlib import Path
import xml.etree.ElementTree as ET
root = Path(sys.argv[1])
version = sys.argv[2]
description = f"Version {version}, open release notes"
xml = sorted(root.glob("[0-9][0-9]-reader-version.xml"))[-1]
nodes = list(ET.parse(xml).getroot().iter("node"))
texts = [node.get("text") or "" for node in nodes]
descriptions = [node.get("content-desc") or "" for node in nodes]
assert version not in texts, "the chat bar must carry no version label"
assert description not in descriptions, "the chat bar must carry no version label"
assert "verify-session" in texts, "the chat bar must carry the session title pill"
assert "Session actions" in descriptions, descriptions
assert not any(text.startswith("Version ") for text in texts), texts
(root / "reader-version.json").write_text(json.dumps({
    "chatBarTitle": "verify-session",
    "chatBarVersionLabel": None,
    "absentText": version,
    "absentDescription": description,
    "chatBarTexts": texts,
    "chatBarDescriptions": descriptions,
    "xml": xml.name,
}) + "\n")
PY
tap_desc 'Session actions'
tap_text More
wait_for_text 'Release notes'
tap_text 'Release notes'
wait_for_text 'App updates'
shot reader-updates
python3 - "$EVIDENCE" <<'PY'
import json
import sys
from pathlib import Path
import xml.etree.ElementTree as ET
root = Path(sys.argv[1])
xml = sorted(root.glob("[0-9][0-9]-reader-updates.xml"))[-1]
texts = [node.get("text") or "" for node in ET.parse(xml).getroot().iter("node")]
assert "App updates" in texts, texts
(root / "reader-updates.json").write_text(json.dumps({"screen": "App updates", "texts": texts, "xml": xml.name}) + "\n")
PY
adb shell input keyevent KEYCODE_BACK
wait_for_text Inbox
tap_text All
tap_text verify-session
wait_for_text 'Message verify-session'
source "$scripts/ai-switch-drive.sh"
