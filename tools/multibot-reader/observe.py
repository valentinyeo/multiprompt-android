#!/usr/bin/env python3
import json
import os
from pathlib import Path
import subprocess
import sys

home = Path.home() / '.multibot'
env = dict(os.environ)
env['PATH'] = str(Path.home() / '.local/bin') + os.pathsep + env.get('PATH', '')
child = subprocess.Popen([str(home / 'multibotd.real'), '--stdio'], stdin=subprocess.PIPE, env=env)
with (home / 'android-requests.jsonl').open('a', buffering=1) as log:
    for line in sys.stdin.buffer:
        request = json.loads(line)
        log.write(json.dumps({'pid': os.getpid(), 'child': child.pid, **request}) + '\n')
        child.stdin.write(line)
        child.stdin.flush()
child.stdin.close()
sys.exit(child.wait())
