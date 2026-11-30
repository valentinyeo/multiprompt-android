#!/usr/bin/env python3
import json
import os
from pathlib import Path
import sys
import time

HOME = Path.home()
ROOT = HOME / '.multibot'
LOG = ROOT / 'agy-stub-log.jsonl'
SLOW_SECONDS = float(os.environ.get('AGY_STUB_SLOW_SECONDS', '0'))


def emit(value):
    sys.stdout.write(json.dumps(value) + '\n')
    sys.stdout.flush()


steps = 0
for line in sys.stdin:
    line = line.strip()
    if not line:
        continue
    event = json.loads(line)
    if event.get('event') != 'user':
        continue
    text = ((event.get('message') or {}).get('content') or '')
    steps += 1
    with LOG.open('a') as log:
        log.write(json.dumps({'step': steps, 'text': text, 'at': time.time()}) + '\n')
    if steps == 1 and SLOW_SECONDS > 0:
        time.sleep(SLOW_SECONDS)
    emit({'event': 'init', 'conversation_id': f'stub-conversation-{steps}'})
    emit({'event': 'step_update', 'step_type': 'agent_response', 'step_index': steps, 'state': 'DONE', 'text_delta': f'AGY_STUB_REPLY_{steps}'})
    emit({'event': 'result', 'result': {'status': 'SUCCESS', 'finished_reason': 'stop'}})
    break
