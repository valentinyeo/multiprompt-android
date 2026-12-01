import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

const workflow = readFileSync(new URL('../../.github/workflows/release.yml', import.meta.url), 'utf8');

const buildObserved = [5.9, 6.0, 6.0, 6.0, 6.0, 6.2, 6.2, 8.0, 8.2, 8.5];
const observed = {
  'Build signed release APK': buildObserved,
  'Build signed M3 APK': buildObserved,
  'Launch signed M3 APK': [0.9, 0.9, 0.9, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0, 1.0],
};

const jobs = ['build-and-publish', 'build-and-publish-m3'].map(name => {
  const body = workflow.split(`  ${name}:\n`)[1]?.split(/^  [\w-]+:\n/m)[0];
  assert.ok(body, `missing release job ${name}`);
  return {
    name,
    minutes: Number(body.match(/^    timeout-minutes: (\d+)$/m)?.[1]),
    blocks: body.split(/(?=^      - )/m).slice(1),
  };
});
const blocks = jobs.flatMap(job => job.blocks);
const label = block => block.match(/^      - name: (.+)$/m)?.[1] ?? block.match(/^      - uses: (\S+)$/m)?.[1];
const limit = block => Number(block.match(/^        timeout-minutes: (\d+)$/m)?.[1]);
const slowestJob = 17.5;

test('every release step carries a hard time limit', () => {
  for (const [index, count] of [15, 19].entries()) {
    assert.equal(jobs[index].blocks.length, count, `${jobs[index].name} step count changed, recheck the limits`);
    assert.ok(Number.isInteger(jobs[index].minutes), `${jobs[index].name} has no timeout-minutes`);
  }
  for (const block of blocks) {
    const name = label(block);
    assert.ok(name, `Unnamed release step:\n${block.slice(0, 120)}`);
    const minutes = limit(block);
    assert.ok(Number.isInteger(minutes) && minutes > 0, `${name} has no timeout-minutes`);
  }
});

test('each limit is sized from the last ten successful release runs', () => {
  for (const block of blocks) {
    const name = label(block);
    const minutes = limit(block);
    if (observed[name]) {
      const max = Math.max(...observed[name]);
      assert.ok(minutes >= Math.ceil(max), `${name} limit ${minutes} is tighter than the slowest healthy run ${max}`);
      assert.ok(minutes <= max + 30, `${name} limit ${minutes} leaves more than 30 minutes for a hang`);
    }
  }
  for (const { name, minutes } of jobs) {
    assert.ok(minutes >= slowestJob, `${name} limit ${minutes} is tighter than the slowest healthy job ${slowestJob}`);
    assert.ok(minutes <= slowestJob + 40, `${name} limit ${minutes} lets one release hold the channel for too long`);
  }
});

test('the signed launch gate stays bounded', () => {
  const launch = blocks.find(block => label(block) === 'Launch signed M3 APK');
  assert.match(launch, /timeout-minutes: 5\n/);
  assert.match(launch, /emulator-boot-timeout: 180/);
});