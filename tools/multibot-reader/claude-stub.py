#!/usr/bin/env python3
import json
from pathlib import Path
import sys
import time

HOME = Path('/home/verifyssh')
TRANSCRIPT = HOME / '.claude/projects/-home-verifyssh/android-claude.jsonl'
GATE = HOME / '.multibot/claude-release'
REPLY = 'CLAUDE_STUB_REPLY'

arguments = sys.argv[1:]
prompt = arguments[-1] if arguments else ''
if any('FIRST_ANDROID_216' in a for a in arguments):
    deadline = time.time() + 60
    while not GATE.exists() and time.time() < deadline:
        time.sleep(0.2)

timestamp = time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime())
seq = int(time.time() * 1000)
user = {'type': 'user', 'role': 'user', 'uuid': f'u{seq}', 'timestamp': timestamp, 'cwd': str(HOME),
        'message': {'role': 'user', 'content': prompt}}
assistant = {'type': 'assistant', 'role': 'assistant', 'uuid': f'a{seq}', 'timestamp': timestamp, 'cwd': str(HOME),
             'message': {'role': 'assistant', 'content': [{'type': 'text', 'text': REPLY}]}}
with TRANSCRIPT.open('a') as transcript:
    transcript.write(json.dumps(user) + '\n')
    transcript.write(json.dumps(assistant) + '\n')
print(json.dumps({'type': 'result', 'subtype': 'success', 'is_error': False, 'duration_ms': 0,
                  'result': REPLY, 'session_id': 'stub'}))
