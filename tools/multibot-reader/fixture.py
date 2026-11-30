import hashlib
import json
from pathlib import Path
import sys
import time

HOME = Path('/home/verifyssh')
ROOT = HOME / '.multibot'
AGY_FILE = hashlib.sha256(b'antigravity:android-antigravity').hexdigest()[:32] + '.history.jsonl'
AGENTS = ['claude', 'antigravity', 'codex', 'pi', 'cursor']
ARCHIVED = 'android-archived'


def path(agent):
    return {
        'antigravity': ROOT / 'history' / AGY_FILE,
        'claude': HOME / '.claude/projects/-home-verifyssh/android-claude.jsonl',
        'codex': HOME / '.codex/sessions/2026/11/29/rollout-android-codex.jsonl',
        'pi': HOME / '.pi/agent/sessions/android/android-pi.jsonl',
        'cursor': HOME / '.cursor/projects/android/agent-transcripts/android-cursor/android-cursor.jsonl',
        'archived': ROOT / 'history/fedcba9876543210fedcba9876543210.history.jsonl',
    }[agent]


def row(agent, index, text):
    timestamp = time.strftime('%Y-%m-%dT%H:%M:%SZ', time.gmtime())
    if agent in ('antigravity', 'archived'):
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


def requests():
    log = ROOT / 'android-requests.jsonl'
    return [json.loads(line) for line in log.read_text().splitlines()] if log.exists() else []


def seed():
    (ROOT / 'history').mkdir(parents=True, exist_ok=True)
    (ROOT / 'bin').mkdir(parents=True, exist_ok=True)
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
    path('archived').parent.mkdir(parents=True, exist_ok=True)
    metadata['sessions'][ARCHIVED] = {'agent': 'antigravity', 'title': 'Android archived', 'cwd': str(HOME), 'source_path': str(path('archived')), 'updated_at_ms': int(time.time() * 1000)}
    with path('archived').open('w') as output:
        output.write(json.dumps({'type': 'multibot_meta', 'session_id': ARCHIVED, 'agent': 'antigravity', 'cwd': str(HOME), 'title': 'Android archived'}) + '\n')
        output.write(json.dumps(row('archived', 0, 'NEWEST_ANDROID_216_archived')) + '\n')
    write_archive(ARCHIVED, str(path('archived')))
    (ROOT / 'metadata.json').write_text(json.dumps(metadata))


def write_archive(session_id, source_path):
    store_path = ROOT / 'archive.json'
    store = {}
    if store_path.exists():
        store = json.loads(store_path.read_text()).get('archived', {})
    store[session_id] = {'kill_process': False, 'archived_at_ms': int(time.time() * 1000), 'agent': 'antigravity', 'source_path': source_path}
    store_path.write_text(json.dumps({'archived': store}))


def proof():
    log = requests()
    forbidden = set(request['op'] for request in log) - {'hello', 'list_sessions', 'watch_directory', 'unwatch_directory', 'watch_session', 'unwatch_session', 'read_history',
                                                         'send_prompt', 'cancel_queued_prompt', 'interrupt_session', 'spawn_session'}
    assert not forbidden, forbidden
    assert any(r['op'] == 'read_history' and r.get('before_offset', 0) > 0 for r in log), log
    for agent in ['antigravity', 'claude']:
        assert any(r['op'] == 'watch_session' and r['agent'] == agent for r in log)
    assert any(r['op'] == 'unwatch_session' for r in log)
    assert any(r['op'] == 'unwatch_directory' for r in log)
    assert 'LIVE_ANDROID_215' in path('antigravity').read_text()

    accepted = [r for r in log if r['op'] == 'send_prompt']
    assert accepted, log
    assert any('QUEUED_ANDROID_216' in r['text'] for r in accepted), accepted
    assert any('DAEMON_ANDROID_216' in r['text'] for r in accepted), accepted
    assert all(row.get('client_request_id') for row in accepted), accepted
    assert any('ARCHIVE_ANDROID_216' in r['text'] for r in accepted), accepted
    assert any(r['op'] == 'cancel_queued_prompt' for r in log), log
    interrupt = [r for r in log if r['op'] == 'interrupt_session']
    assert interrupt, log
    assert any(r.get('agent') == 'antigravity' for r in interrupt), interrupt
    spawn = [r for r in log if r['op'] == 'spawn_session']
    assert spawn, log
    assert any('multibot fixture 216' in r['cwd'] for r in spawn), spawn
    assert any(r['agent'] == 'antigravity' for r in spawn), spawn
    print(json.dumps({
        'result': 'MULTIBOT_READER_PROVEN',
        'operations': sorted(set(r['op'] for r in log)),
        'older_offsets': [r['before_offset'] for r in log if r['op'] == 'read_history'],
        'send_texts': [r['text'] for r in accepted],
        'spawn_cwd': [r['cwd'] for r in spawn],
        'agents': AGENTS,
    }, indent=2))


if sys.argv[1] == 'seed':
    seed()
elif sys.argv[1] == 'append':
    append(sys.argv[2], sys.argv[3], sys.argv[4])
elif sys.argv[1] == 'archive':
    write_archive(sys.argv[2], str(path('antigravity')))
elif sys.argv[1] == 'proof':
    proof()
else:
    raise SystemExit('unknown fixture action')
