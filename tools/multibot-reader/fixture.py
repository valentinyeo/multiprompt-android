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


def seed_commands():
    commands = HOME / '.claude/commands'
    commands.mkdir(parents=True, exist_ok=True)
    (commands / 'android-wave.md').write_text(
        '---\ndescription: Wave three android command\n---\nSay the Wave three greeting.\n'
    )
    skill = HOME / '.codex/skills/android-wave'
    skill.mkdir(parents=True, exist_ok=True)
    (skill / 'SKILL.md').write_text(
        '---\nname: android-wave\ndescription: Wave three android skill\n---\nCodex skill body.\n'
    )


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
                entry = row(agent, index, text)
                if agent == 'claude' and index == 239:
                    entry['message']['content'] += [
                        {'type': 'tool_use', 'id': 'edit-218', 'name': 'Edit', 'summary': 'Update config',
                         'input': {'file_path': '/home/verifyssh/config.json', 'description': 'Update config',
                                   'old_string': 'removed', 'new_string': 'added'}},
                        {'type': 'tool_use', 'id': 'todos-218', 'name': 'TodoWrite',
                         'input': {'todos': [{'content': 'Verify Wave 4 todos', 'status': 'in_progress'}]}},
                    ]
                output.write(json.dumps(entry) + '\n')
                if agent == 'claude' and index == 239:
                    output.write(json.dumps({
                        'type': 'user', 'uuid': 'results-218', 'timestamp': entry['timestamp'],
                        'message': {'role': 'user', 'content': [
                            {'type': 'tool_result', 'tool_use_id': 'edit-218', 'content': 'TOOL_OUTPUT_218'},
                            {'type': 'tool_result', 'tool_use_id': 'todos-218', 'content': 'Saved'},
                        ]},
                    }) + '\n')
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


def held():
    marker = ROOT / 'claude-held'
    deadline = time.monotonic() + 30
    while not marker.exists() and time.monotonic() < deadline:
        time.sleep(0.2)
    assert marker.exists(), 'Claude stub never entered the held first turn'
    assert marker.read_text() == 'FIRST_ANDROID_216'
    assert not (ROOT / 'claude-release').exists(), 'First turn released before cancellation'
    transcript = path('claude').read_text()
    assert 'CLAUDE_STUB_REPLY' not in transcript, 'First turn completed before cancellation'
    assert 'QUEUED_ANDROID_216' not in transcript, 'Queued turn reached the harness'
    return {'held': marker.read_text(), 'released': False}


def cancelled():
    state = held()
    cancels = [r for r in requests() if r['op'] == 'cancel_queued_prompt' and r['session_id'] == 'android-claude']
    assert len(cancels) == 1 and cancels[0]['message_id'], cancels
    return {**state, 'cancelled_message_id': cancels[0]['message_id']}


def proof():
    log = requests()
    forbidden = set(request['op'] for request in log) - {'hello', 'list_sessions', 'watch_directory', 'unwatch_directory', 'watch_session', 'unwatch_session', 'read_history',
                                                         'send_prompt', 'cancel_queued_prompt', 'interrupt_session', 'spawn_session',
                                                         'list_commands', 'list_harnesses', 'switch_harness', 'send_cross_session', 'list_project_dirs', 'get_repo_favicon', 'ping',
                                                         'list_lifecycle_sessions', 'rename_session', 'archive_session', 'unarchive_session'}
    assert not forbidden, forbidden
    renames = [r for r in log if r['op'] == 'rename_session']
    assert any(r['session_id'] == 'android-claude' and r['title'] == 'Renamed Wave 4' for r in renames), renames
    archives = [r for r in log if r['op'] == 'archive_session']
    assert any(r['session_id'] == 'android-claude' and r['kill_process'] is False for r in archives), archives
    assert any(r['op'] == 'unarchive_session' and r['session_id'] == 'android-claude' for r in log), log
    metadata = json.loads((ROOT / 'metadata.json').read_text())
    assert metadata['sessions']['android-claude']['title'] == 'Renamed Wave 4', metadata
    assert 'android-claude' not in json.loads((ROOT / 'archive.json').read_text()).get('archived', {})
    transcript = path('claude').read_text()
    assert 'TOOL_OUTPUT_218' in transcript and 'Verify Wave 4 todos' in transcript
    assert 'FIRST_ANDROID_216' in transcript and 'CLAUDE_STUB_REPLY' in transcript
    assert 'QUEUED_ANDROID_216' not in transcript, 'Cancelled queued turn reached the harness'
    assert any(r['op'] == 'list_lifecycle_sessions' for r in log), log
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

    list_commands = [r for r in log if r['op'] == 'list_commands']
    assert any(r.get('agent') == 'claude' for r in list_commands), list_commands
    assert any(r.get('agent') == 'codex' for r in list_commands), list_commands
    assert any(r['op'] == 'list_harnesses' for r in log), log
    optioned = [r for r in log if r['op'] == 'send_prompt' and r.get('text') == 'OPTIONS_ANDROID_217']
    assert optioned, log
    assert all(r.get('options', {}).get('effort') == 'high' for r in optioned), optioned
    assert all(r.get('options', {}).get('permission') == 'ask' for r in optioned), optioned
    assert not any(r['op'] == 'send_prompt' and r['text'].strip() == '/memory' for r in log), log
    quoted = [r for r in log if r['op'] == 'send_prompt' and r['text'].lstrip().startswith('> @multibot fixture')]
    assert quoted, log
    crosses = [r for r in log if r['op'] == 'send_cross_session']
    assert len(crosses) == 1, crosses
    assert 'MENTION_ANDROID_217' in crosses[0]['text'], crosses
    assert not crosses[0]['text'].lstrip().startswith('>'), crosses
    assert crosses[0]['from_session_id'] == 'android-claude', crosses
    assert crosses[0]['target_session_id'] not in ('android-claude', ''), crosses
    switches = [r for r in log if r['op'] == 'switch_harness']
    assert len(switches) == 1, switches
    assert switches[0]['session']['id'] == 'android-codex', switches
    assert switches[0]['target']['agent'] == 'antigravity', switches
    assert len(switches[0]['context']['turns']) <= 24, switches
    assert switches[0]['target']['label'], switches
    print(json.dumps({
        'result': 'MULTIBOT_READER_PROVEN',
        'operations': sorted(set(r['op'] for r in log)),
        'older_offsets': [r['before_offset'] for r in log if r['op'] == 'read_history'],
        'send_texts': [r['text'] for r in accepted],
        'spawn_cwd': [r['cwd'] for r in spawn],
        'cross_session_texts': [r['text'] for r in crosses],
        'switch_target': [r['target']['agent'] for r in switches],
        'optioned_sends': len(optioned),
        'renamed': [r['title'] for r in renames],
        'archive_kill_process': [r['kill_process'] for r in archives],
        'restored': 'android-claude',
        'agents': AGENTS,
    }, indent=2))


if sys.argv[1] == 'seed':
    seed()
    seed_commands()
elif sys.argv[1] == 'append':
    append(sys.argv[2], sys.argv[3], sys.argv[4])
elif sys.argv[1] == 'archive':
    write_archive(sys.argv[2], str(path('antigravity')))
elif sys.argv[1] == 'held':
    print(json.dumps(held()))
elif sys.argv[1] == 'cancelled':
    print(json.dumps(cancelled()))
elif sys.argv[1] == 'proof':
    proof()
else:
    raise SystemExit('unknown fixture action')
