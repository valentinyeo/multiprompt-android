#!/usr/bin/env python3
import json
from pathlib import Path
import sys
import time

HOME = Path('/home/verifyssh')
TRANSCRIPT = HOME / '.claude/projects/-home-verifyssh/android-claude.jsonl'
GATE = HOME / '.multibot/claude-release'

arguments = sys.argv[1:]
prompt = arguments[-1] if arguments else ''
if 'OPTIONS_ANDROID_217' in prompt:
    reply = 'CLAUDE_STUB_OPTIONS_217'
elif 'ignore this' in prompt:
    reply = 'CLAUDE_STUB_QUOTED_217'
elif 'MENTION_ANDROID_217' in prompt:
    reply = 'CLAUDE_STUB_MENTION_217'
else:
    reply = 'CLAUDE_STUB_REPLY'
if any('FIRST_ANDROID_216' in a for a in arguments):
    deadline = time.time() + 60
    while not GATE.exists() and time.time() < deadline:
        time.sleep(0.2)

timestamp = time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime())
seq = int(time.time() * 1000)
user = {'type': 'user', 'role': 'user', 'uuid': f'u{seq}', 'timestamp': timestamp, 'cwd': str(HOME),
        'message': {'role': 'user', 'content': prompt}}
assistant = {'type': 'assistant', 'role': 'assistant', 'uuid': f'a{seq}', 'timestamp': timestamp, 'cwd': str(HOME),
             'message': {'role': 'assistant', 'content': [{'type': 'text', 'text': reply}]}}
with TRANSCRIPT.open('a') as transcript:
    transcript.write(json.dumps(user) + '\n')
    transcript.write(json.dumps(assistant) + '\n')
print(json.dumps({'type': 'result', 'subtype': 'success', 'is_error': False, 'duration_ms': 0,
                  'result': reply, 'session_id': 'stub'}))
