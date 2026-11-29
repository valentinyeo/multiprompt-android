import json
from pathlib import Path
import sys
import time

HOME = Path('/home/verifyssh')
ROOT = HOME / '.multibot'
AGENTS = ['claude', 'antigravity', 'codex', 'pi', 'cursor']


def path(agent):
    return {
        'antigravity': ROOT / 'history/0123456789abcdef0123456789abcdef.history.jsonl',
        'claude': HOME / '.claude/projects/android/android-claude.jsonl',
        'codex': HOME / '.codex/sessions/2026/11/29/rollout-android-codex.jsonl',
        'pi': HOME / '.pi/agent/sessions/android/android-pi.jsonl',
        'cursor': HOME / '.cursor/projects/android/agent-transcripts/android-cursor/android-cursor.jsonl',
    }[agent]


def row(agent, index, text):
    timestamp = time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime())
    if agent == 'antigravity':
        return {'type': 'multibot_history', 'row': {'id': f'm{index}', 'role': 'assistant', 'text': text, 'timestamp_ms': int(time.time() * 1000)}}
    if agent == 'codex':
        return {'type': 'event_msg', 'timestamp': timestamp, 'payload': {'type': 'agent_message', 'message': text}}
    message = {'role': 'assistant', 'content': [{'type': 'text', 'text': text}]}
    if agent == 'pi':
        return {'type': 'message', 'id': f'm{index}', 'timestamp': timestamp, 'message': message}
    return {'type': 'assistant', 'role': 'assistant', 'uuid': f'm{index}', 'timestamp': timestamp, 'cwd': str(HOME), 'message': message}


def append(agent, index, text):
    with path(agent).open('a') as output:
        output.write(json.dumps(row(agent, index, text)) + '\n')


if sys.argv[1] == 'seed':
    (ROOT / 'history').mkdir(parents=True, exist_ok=True)
    metadata = {'sessions': {}}
    for agent in AGENTS:
        path(agent).parent.mkdir(parents=True, exist_ok=True)
        metadata['sessions'][f'android-{agent}'] = {'agent': agent, 'title': f'Android {agent}', 'cwd': str(HOME), 'source_path': str(path(agent)), 'updated_at_ms': int(time.time() * 1000)}
        with path(agent).open('w') as output:
            header = {'type': 'multibot_meta', 'session_id': f'android-{agent}', 'agent': agent, 'cwd': str(HOME), 'title': f'Android {agent}'}
            if agent == 'codex':
                header = {'type': 'session_meta', 'payload': {'id': 'android-codex', 'cwd': str(HOME)}}
            elif agent == 'pi':
                header = {'type': 'session', 'id': 'android-pi', 'cwd': str(HOME)}
            output.write(json.dumps(header) + '\n')
            for index in range(240):
                text = 'OLDER_ANDROID_215' if index == 0 else f'History {index}'
                if index == 239:
                    text = f'NEWEST_ANDROID_215_{agent}'
                output.write(json.dumps(row(agent, index, text)) + '\n')
    (ROOT / 'metadata.json').write_text(json.dumps(metadata))
elif sys.argv[1] == 'append':
    append(sys.argv[2], sys.argv[3], sys.argv[4])
elif sys.argv[1] == 'proof':
    requests = [json.loads(line) for line in (ROOT / 'android-requests.jsonl').read_text().splitlines()]
    forbidden = set(request['op'] for request in requests) - {'hello', 'list_sessions', 'watch_directory', 'unwatch_directory', 'watch_session', 'unwatch_session', 'read_history'}
    assert not forbidden, forbidden
    assert any(r['op'] == 'read_history' and r.get('before_offset', 0) > 0 for r in requests), requests
    for agent in ['antigravity', 'claude']:
        assert any(r['op'] == 'watch_session' and r['agent'] == agent for r in requests)
    assert any(r['op'] == 'unwatch_session' for r in requests)
    assert any(r['op'] == 'unwatch_directory' for r in requests)
    assert 'LIVE_ANDROID_215' in path('antigravity').read_text()
    print(json.dumps({'result': 'MULTIBOT_READER_PROVEN', 'operations': sorted(set(r['op'] for r in requests)), 'older_offsets': [r['before_offset'] for r in requests if r['op'] == 'read_history'], 'agents': AGENTS}, indent=2))
else:
    raise SystemExit('unknown fixture action')
