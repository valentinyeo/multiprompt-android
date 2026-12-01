import assert from 'node:assert/strict';
import { spawnSync } from 'node:child_process';
import { chmodSync, mkdtempSync, readFileSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';

const script = fileURLToPath(new URL('gh-api-retry.sh', import.meta.url));
const workflow = readFileSync(new URL('../../.github/workflows/release.yml', import.meta.url), 'utf8');

function run(answers) {
  const directory = mkdtempSync(path.join(tmpdir(), 'gh-api-retry-'));
  const counter = path.join(directory, 'calls');
  writeFileSync(path.join(directory, 'answers'), `${answers.join('\n')}\n`);
  const gh = path.join(directory, 'gh');
  writeFileSync(
    gh,
    [
      '#!/usr/bin/env bash',
      `echo x >> "${counter}"`,
      `line="$(sed -n "$(wc -l < "${counter}")p" "${directory}/answers")"`,
      'case "$line" in ok) exit 0 ;; notfound) echo "release not found" >&2; exit 1 ;; *) echo "HTTP 502: Bad Gateway (https://api.github.com/repos/x/releases)" >&2; exit 1 ;; esac'
    ].join('\n')
  );
  chmodSync(gh, 0o755);
  const result = spawnSync('bash', [script, 'gh', 'release', 'upload', 'android-latest'], {
    encoding: 'utf8',
    env: { ...process.env, PATH: `${directory}:${process.env.PATH}`, GH_API_RETRY_DELAY_SECONDS: '0' }
  });
  return { result, calls: (readFileSync(counter, 'utf8').match(/x/g) ?? []).length };
}

test('a transient GitHub 502 is retried and the publish then passes', () => {
  const { result, calls } = run(['502', 'ok']);
  assert.equal(result.status, 0, result.stderr);
  assert.equal(calls, 2);
  assert.match(result.stderr, /transient GitHub API failure on attempt 1/);
});

test('a persistent GitHub 502 gives up after three attempts', () => {
  const { result, calls } = run(['502', '502', '502', 'ok']);
  assert.equal(result.status, 1);
  assert.equal(calls, 3);
  assert.match(result.stderr, /gave up after 3 attempts/);
});

test('a real error fails at once without a retry', () => {
  const { result, calls } = run(['notfound', 'ok']);
  assert.equal(result.status, 1);
  assert.equal(calls, 1);
});

test('both fixed channels publish through the retry helper', () => {
  for (const channel of ['android-latest', 'android-m3-latest']) {
    const block = workflow.split(/(?=^      - )/m).find(value => value.startsWith(`      - name: Publish fixed ${channel} channel\n`));
    assert.ok(block, `missing publish step for ${channel}`);
    for (const command of ['release view', 'release upload', 'release edit', 'release create']) {
      assert.match(block, new RegExp(`bash tools/ci/gh-api-retry\\.sh gh ${command} ${channel}`), `${channel} must retry gh ${command}`);
    }
  }
});
