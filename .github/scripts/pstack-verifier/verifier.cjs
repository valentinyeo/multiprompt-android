#!/usr/bin/env node
'use strict';

const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { execFileSync } = require('node:child_process');
const coverageGate = require('./coverage.cjs');

const AUTHOR = 'github-actions';
const MARKER_PREFIX = 'pstack-verifier:v1';
const VERDICTS = ['PASS', 'PASS+NOTES', 'FAIL'];
const SMOKE_JOURNEY = coverageGate.registry.smoke;
const MAX_EVIDENCE_LINES = 8;
const MAX_LINE = 400;
const PER_SIDE_CHARS = 20_000;
const TRANSCRIPT_TAIL_CHARS = 2_500;
const SMALL_FILE_BYTES = 1_500;
const EXIT_LINES_CHARS = 1_200;
const RESULT_FILE = 'side-result.json';
const SOURCE_FILE = 'app-source-sha.txt';
const VERDICT_SUMMARY = 'Head journey results decide this check.';
const PASSING = ['PASS', 'PASS+NOTES'];
const NAMED_UNCOVERED = 10;
const NO_COVERAGE_RECORD = 'No coverage record: the pick step recorded no changed product files, so a pass is not evidence that everything was covered. Re-run the verifier so its pick step writes the selection.';
const UNCOVERED_FIX = 'Add or select a journey that exercises';

const ALLOWLIST = coverageGate.prJourneys;
const BUG_WORD = /\b(?:fix|fixed|fixes|fixing|bug|bugs|bugfix)\b/i;
const PRODUCT_ASSERTION = 'PRODUCT_ASSERTION_FAILED';
const VISIBLE_APP_PATH = /^app\/src\/(?:main|debug|release|m3)\/(?:(?:.+\/)?ui\/|res\/)/;
const PRODUCT_APP_PATH = /^app\/(?:src\/(?:main|debug|release|m3)\/|build\.gradle\.kts$)/;

const PRIORITY_FILES = [
  RESULT_FILE,
  SOURCE_FILE,
  'driver-transcript.txt',
  'revision.txt',
  'version-label.txt',
  'ssh-auth.txt',
  'package.txt',
  'activity.txt',
];
const SKIPPED_FILES = /^(?:logcat|build|sdk-install|kernel|processes|memory|emulator)/i;

const oneLine = (value, limit = MAX_LINE) => String(value ?? '').replace(/\s+/g, ' ').trim().slice(0, limit);

function escapeText(value) {
  return String(value ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/@/g, '@​')
    .replace(/\]\(/g, '] (');
}

function validateFeatures(raw) {
  const requested = Array.isArray(raw) ? raw.map(item => String(item ?? '').trim()) : [];
  const features = [];
  const dropped = [];
  for (const name of requested) {
    if (features.includes(name) || dropped.includes(name)) continue;
    if (ALLOWLIST.includes(name)) features.push(name);
    else dropped.push(name);
  }
  return { features, dropped };
}

function includeRequiredJourneys(picked, plan, diff = '', changed, files) {
  const selection = coverageGate.selectionForChange(diff, files);
  const mapped = changed ?? selection.required;
  const direct = [...new Set([...selection.direct, ...coverageGate.changedRecipes(diff, files)])];
  const required = [...new Set([
    ...mapped,
    ...plan.outcomes.map(id => coverageGate.registry.outcomes[id]?.journey),
  ].filter(name => ALLOWLIST.includes(name)))];
  const { features: requiredFeatures } = validateFeatures(required);
  const outcomes = plan.outcomes.map(id => coverageGate.registry.outcomes[id]?.journey).filter(Boolean);
  const { features, dropped: capDropped } = coverageGate.capPrJourneys(requiredFeatures, { outcomes, direct, smoke: selection.smoke });
  const invalidDropped = (picked.dropped ?? []).filter(name => !features.includes(name));
  return {
    ...picked,
    features,
    dropped: [...new Set([...invalidDropped, ...capDropped])],
    smoke: false,
    harnessSmoke: selection.shared ? selection.smoke : [],
  };
}

function journeyRunners(features) {
  return Object.fromEntries(features.map(name => {
    const runner = coverageGate.registry.journeys[name].runner;
    return [name, {
      feature: runner.inputs.feature ?? name,
      candidate: runner.kind === 'signed',
      ...Object.fromEntries(['released_chat', 'pins_scroll', 'release_choices', 'released_robots'].map(flag => [flag, runner.inputs[flag] === true])),
    }];
  }));
}

async function nightly() {
  setOutputs({ matrix: JSON.stringify({ include: Object.entries(journeyRunners(ALLOWLIST)).map(([journey, runner]) => ({ journey, ...runner })) }) });
}

function saysBug(text) {
  return BUG_WORD.test(String(text ?? ''));
}

function loadTicketTitles(directory = path.join(__dirname, '../../../tools/release-notes/titles')) {
  const titles = {};
  try {
    for (const name of fs.readdirSync(directory).sort()) {
      const match = /^((?:IGSH|HYCI)-[1-9]\d*)\.txt$/.exec(name);
      if (match) titles[match[1]] = fs.readFileSync(path.join(directory, name), 'utf8').replace(/\n$/, '');
    }
  } catch {
    return titles;
  }
  return titles;
}

function isBugFix({ title = '', body = '', changeKind = '', tickets = {} } = {}) {
  if (changeKind === 'tooling') return false;
  if (changeKind === 'bug') return true;
  if (saysBug(title)) return true;
  const ids = `${title}\n${body}`.match(/\b[A-Z][A-Z0-9]+-\d+\b/g) ?? [];
  return ids.some(id => saysBug(tickets[id]));
}

function isVisibleChange({ diff = '', files = [], changeKind = '', changedOutcomes = [] } = {}) {
  const paths = [...coverageGate.changedPaths(diff, files)];
  if (paths.some(file => VISIBLE_APP_PATH.test(file))) return true;
  if (changeKind === 'tooling') return false;
  const outcomes = Array.isArray(changedOutcomes) ? changedOutcomes.filter(Boolean) : [];
  if (!outcomes.length || !['product', 'bug'].includes(changeKind)) return false;
  if (paths.length && !paths.some(file => PRODUCT_APP_PATH.test(file))) return false;
  return true;
}

function uncoveredReason(files) {
  const plural = files.length > 1;
  const named = files.slice(0, NAMED_UNCOVERED).join(', ') + (files.length > NAMED_UNCOVERED ? ` and ${files.length - NAMED_UNCOVERED} more` : '');
  return `${files.length} changed product file${plural ? 's' : ''} no planned journey exercises: ${named}. ${UNCOVERED_FIX} ${plural ? 'them' : 'it'}, then re-run the verifier.`;
}

function uncovered_gate(selection, verdict = 'PASS') {
  if (!PASSING.includes(verdict)) return '';
  if (!selection || typeof selection !== 'object' || !Array.isArray(selection.unmapped)) return NO_COVERAGE_RECORD;
  const files = coverageGate.productFiles(selection.unmapped);
  return files.length ? uncoveredReason(files) : '';
}

function coverageSelection(env) {
  if (String(env.COVERAGE_RECORDED ?? '') !== 'yes') return null;
  try {
    const unmapped = JSON.parse(env.UNMAPPED ?? 'null');
    return Array.isArray(unmapped) ? { unmapped } : null;
  } catch {
    return null;
  }
}

function applyRules({ features, conclusions, notDrivenReason, smoke = false, featureProof, redOnMain = [], redOnMainUrl = '', redOnMainNote = '', direct = [], speed = null, coverage = null }) {
  const notes = [];
  let verdict = 'PASS';
  const knownRed = Array.isArray(redOnMain) ? redOnMain : [];
  const changedDirect = new Set(Array.isArray(direct) ? direct : []);
  const journeys = features.map(feature => {
    const conclusion = conclusions?.[feature] ?? null;
    const passed = conclusion === 'success';
    return { feature, conclusion, passed, redOnMain: !passed && knownRed.includes(feature), direct: changedDirect.has(feature) };
  });
  const alreadyRed = journeys.filter(journey => journey.redOnMain && !journey.direct);
  const failed = journeys.filter(journey => !journey.passed && (!journey.redOnMain || journey.direct));
  if (failed.length) {
    verdict = 'FAIL';
    notes.push(`Journey not passed: ${failed.map(journey => `${journey.feature} (${journey.conclusion ?? 'no result'})`).join(', ')}.`);
  }
  const blockedRed = failed.filter(journey => journey.redOnMain);
  if (blockedRed.length) {
    notes.push(`This PR changes ${blockedRed.map(journey => journey.feature).join(', ')}, so being red on main (${redOnMainUrl ? `nightly ${redOnMainUrl}` : 'nightly run link unavailable'}) does not exempt it: fix its own journey before merge.`);
  }
  for (const journey of alreadyRed) {
    notes.push(`Already red on main (${redOnMainUrl ? `nightly ${redOnMainUrl}` : 'nightly run link unavailable'}): ${journey.feature}; tracked as a ticket, not a PR block.`);
  }
  if (alreadyRed.length && verdict === 'PASS') {
    verdict = 'PASS+NOTES';
  }
  if (redOnMainNote) {
    notes.push(redOnMainNote);
  }
  if (speed?.required === true) {
    if (speed.result === 'success') {
      notes.push('The chat list speed check passed: head does no lazy-list remeasure the base revision does not, and a new reply costs inside the 25% plus two budget.');
    } else {
      verdict = 'FAIL';
      notes.push(`The chat list speed check did not pass (${speed.result || 'no result'}). Head remeasured the chat list from a composition that brought no new reply, or needs more remeasures per reply than the base revision plus the margin; open that run for both counts.`);
    }
  }
  if ((!features.length || smoke) && verdict === 'PASS') {
    verdict = 'PASS+NOTES';
  }
  if (smoke && features.length) {
    notes.push(`Only the smoke journey was driven, so the app still works but this change itself was not exercised. ${oneLine(notDrivenReason, 300) || 'No journey fits this change.'}`.trim());
  }
  if (!features.length) {
    notes.push(`Nothing was driven, so the app was not exercised. ${oneLine(notDrivenReason, 300) || 'No journey fits this change.'}`.trim());
  }
  if (featureProof?.errors.length) {
    notes.push(...featureProof.errors);
  }
  const uncovered = uncovered_gate(coverage, verdict);
  if (uncovered) {
    verdict = 'FAIL';
    notes.push(uncovered);
  }
  return { verdict, journeys, notes };
}

function parentResult({ conclusion, result, sourceSha, mergeBase }) {
  if (sourceSha && mergeBase && sourceSha !== mergeBase) return 'no result';
  if (conclusion === 'success' && result && result.passed === true) return 'passed';
  if (result && result.passed === false && result.productAssertion === true) return 'product assertion';
  if (result && result.passed === false) return 'not passed';
  if (conclusion && conclusion !== 'success') return 'not passed';
  return 'no result';
}

function videoArtifactName(feature, runId, label) {
  return `video-${feature}-${runId}-${label}`;
}

function runArtifacts(repo, runId, run = gh) {
  try {
    const pages = JSON.parse(run(['api', '--paginate', '--slurp', `repos/${repo}/actions/runs/${runId}/artifacts?per_page=100`]));
    return pages.flatMap(page => page.artifacts ?? []);
  } catch {
    return [];
  }
}

function artifactUrl(runUrl, artifact) {
  const id = artifact?.id;
  if (!Number.isInteger(id) || id <= 0 || artifact?.expired) return '';
  const base = String(runUrl ?? '').replace(/\/+$/, '');
  if (!/^https:\/\/[^\s<>"]+$/.test(base)) return '';
  return `${base}/artifacts/${id}`;
}

function videoLinks({ features = [], runId, runUrl, artifacts = [] }) {
  const list = Array.isArray(artifacts) ? artifacts : [];
  const find = (feature, label) => {
    const name = videoArtifactName(feature, runId, label);
    const match = list.find(item => item?.name === name && !item.expired && Number.isInteger(item.id) && item.id > 0);
    return artifactUrl(runUrl, match);
  };
  return features.map(feature => ({
    feature,
    before: find(feature, 'before'),
    after: find(feature, 'after'),
  }));
}

function buildComment({ sha, verdict, summary, journeys, notes, runUrl, videos = [] }) {
  const lines = [`pstack-verifier: ${verdict} @ ${sha}`, '', escapeText(summary), ''];
  lines.push('Journeys driven:');
  if (journeys.length) {
    for (const journey of journeys) lines.push(`- \`${journey.feature}\`: ${journey.passed ? 'passed' : journey.conclusion ? `not passed (${journey.conclusion})` : 'no result'}`);
  } else {
    lines.push('- none');
  }
  lines.push('');
  if (Array.isArray(videos) && videos.length) {
    lines.push('Before and after videos:');
    for (const video of videos) {
      const before = /^https:\/\/[^\s<>")]+$/.test(video.before ?? '') ? `[before](${video.before})` : 'before unavailable';
      const after = /^https:\/\/[^\s<>")]+$/.test(video.after ?? '') ? `[after](${video.after})` : 'after unavailable';
      lines.push(`- \`${video.feature}\`: ${before} | ${after}`);
    }
    lines.push('');
  }
  if (notes.length) {
    lines.push('Pipeline notes:', ...notes.map(note => `- ${escapeText(note)}`), '');
  }
  lines.push('', `Run: ${runUrl}`, '', `<!-- ${MARKER_PREFIX} sha=${sha} -->`);
  return lines.join('\n');
}

function markerFor(sha) {
  return `<!-- ${MARKER_PREFIX} sha=${sha} -->`;
}

function findOwnComment(comments, sha) {
  const marker = markerFor(sha);
  return comments.find(comment => String(comment.user?.login ?? '').replace(/\[bot\]$/, '') === AUTHOR && String(comment.body ?? '').includes(marker)) ?? null;
}

function jobConclusions(jobs, features, prefix = 'journey') {
  const result = {};
  for (const feature of features) {
    const matching = jobs.filter(job => String(job.name ?? '').startsWith(`${prefix} ${feature} `) || String(job.name ?? '') === `${prefix} ${feature}`);
    if (!matching.length) {
      result[feature] = null;
      continue;
    }
    const conclusions = matching.map(job => (job.status === 'completed' ? job.conclusion ?? null : null));
    result[feature] = conclusions.every(value => value === 'success') ? 'success' : conclusions.find(value => value !== 'success') ?? 'unfinished';
  }
  return result;
}

function redJourneys(conclusions) {
  return Object.entries(conclusions ?? {})
    .filter(([, conclusion]) => conclusion && conclusion !== 'success')
    .map(([feature]) => feature)
    .sort();
}

function writeRedJourneys(file, jobs) {
  const red = redJourneys(jobConclusions(jobs, ALLOWLIST, 'nightly'));
  fs.writeFileSync(file, `${JSON.stringify(red, null, 2)}\n`);
  return red;
}

function latestNightlyRun(repo, run = gh) {
  let runs;
  try {
    runs = JSON.parse(run(['run', 'list', '-w', 'android-full.yml', '-b', 'main', '-s', 'completed', '-L', '1', '--json', 'databaseId,url']));
  } catch (error) {
    return { id: '', url: '', reason: `the nightly run list failed (${oneLine(error.message, 200)})` };
  }
  const latest = Array.isArray(runs) ? runs[0] : null;
  const id = latest?.databaseId;
  if (!id) return { id: '', url: '', reason: 'no completed android-full run on main yet' };
  return { id: String(id), url: String(latest.url ?? ''), reason: '' };
}

function downloadRedOnMain(repo, directory, run = gh) {
  const nightly = latestNightlyRun(repo, run);
  if (!nightly.id) return { journeys: [], url: '', note: `No journey counts as red on main: ${nightly.reason}.` };
  try {
    run(['run', 'download', nightly.id, '-R', repo, '-n', 'red-journeys', '-D', directory]);
    const parsed = JSON.parse(fs.readFileSync(path.join(directory, 'red-journeys.json'), 'utf8'));
    const journeys = Array.isArray(parsed) ? parsed.filter(name => typeof name === 'string' && name) : [];
    return { journeys, url: nightly.url, note: '' };
  } catch (error) {
    return { journeys: [], url: nightly.url, note: `No journey counts as red on main: the latest nightly run ${nightly.url || nightly.id} has no readable red-journeys artifact (${oneLine(error.message, 200)}).` };
  }
}

async function redOnMainReport(env) {
  const repo = requireRepo(env);
  const runId = String(env.RUN_ID ?? '');
  if (!/^[0-9]+$/.test(runId)) throw new Error('RUN_ID must be a run number');
  const red = writeRedJourneys(path.resolve(env.RED_JOURNEYS_FILE ?? 'red-journeys.json'), runJobs(repo, runId));
  console.log(`pstack-verifier red-journeys: ${red.length} of ${ALLOWLIST.length} nightly journeys did not pass${red.length ? `: ${red.join(', ')}` : ''}`);
  return red;
}

const gh = (args, input) => execFileSync('gh', args, { encoding: 'utf8', input, maxBuffer: 128 * 1024 * 1024, stdio: ['pipe', 'pipe', 'pipe'] });

function fetchPr(repo, number) {
  return JSON.parse(gh(['api', `repos/${repo}/pulls/${number}`]));
}

function fetchMergeBase(repo, baseRef, head, run = gh) {
  const compare = JSON.parse(run(['api', `repos/${repo}/compare/${encodeURIComponent(baseRef)}...${head}`]));
  const sha = String(compare?.merge_base_commit?.sha ?? '');
  if (!/^[0-9a-f]{40}$/.test(sha)) throw new Error('GitHub returned no merge base commit for the pull request');
  return sha;
}

function fetchDiff(repo, number) {
  return gh(['api', `repos/${repo}/pulls/${number}`, '-H', 'Accept: application/vnd.github.diff']);
}

function doneWhen(body) {
  const lines = String(body ?? '').split('\n');
  const start = lines.findIndex(line => /^\s*(?:#+\s*|\*\*)?done[- ]when\b/i.test(line));
  if (start < 0) return '';
  const out = [lines[start]];
  for (const line of lines.slice(start + 1, start + 25)) {
    if (/^\s*#{1,6}\s/.test(line) && out.length > 1) break;
    out.push(line);
  }
  return out.join('\n').trim();
}

function readText(file, limit) {
  const text = fs.readFileSync(file, 'utf8');
  if (text.includes('\u0000')) return null;
  return text.length > limit ? text.slice(-limit) : text;
}

function listFiles(directory) {
  return fs.readdirSync(directory, { recursive: true, withFileTypes: true })
    .filter(entry => entry.isFile())
    .map(entry => path.relative(directory, path.join(entry.parentPath ?? entry.path, entry.name)).split(path.sep).join('/'))
    .sort();
}

function journeyEvidence(directory, feature) {
  if (!directory || !fs.existsSync(directory)) return 'No evidence artifact was downloaded.';
  const files = listFiles(directory);
  const screenshots = files.filter(file => /\.png$/i.test(file)).length;
  const parts = [`Files: ${files.length} in the artifact, ${screenshots} screenshots you cannot see. Names: ${files.slice(0, 60).join(', ')}`];
  let used = parts[0].length;
  const included = new Set();
  const append = block => {
    if (used + block.length + 1 > PER_SIDE_CHARS) return;
    used += block.length + 1;
    parts.push(block);
  };
  const take = (file, limit) => {
    if (included.has(file)) return;
    const full = path.join(directory, file);
    let text;
    try {
      text = file.endsWith('.xml')
        ? (fs.readFileSync(full, 'utf8').match(/\b(?:text|content-desc)="[^"]+"/g) ?? []).join('\n').slice(0, limit)
        : readText(full, limit);
    } catch {
      return;
    }
    if (!text || !text.trim()) return;
    const before = parts.length;
    append(`--- ${file}${file === 'driver-transcript.txt' ? ' (tail)' : ''}\n${text.trim()}`);
    if (parts.length > before) included.add(file);
  };
  const proof = coverageGate.registry.journeys[feature]?.evidence ?? {};
  const priority = [...new Set([...PRIORITY_FILES.slice(0, 2), ...Object.keys(proof), ...PRIORITY_FILES.slice(2)])];
  for (const file of files.filter(file => /shared-link-(?:down|waiting|recovered)\.xml$|shared-(?:phone|link-down-host)\.json$/.test(file))) take(file, 2_500);
  for (const name of priority) if (files.includes(name)) take(name, proof[name] ?? (name === 'driver-transcript.txt' ? TRANSCRIPT_TAIL_CHARS : SMALL_FILE_BYTES));
  if (files.includes('driver-transcript.txt')) {
    const actions = fs.readFileSync(path.join(directory, 'driver-transcript.txt'), 'utf8').split('\n')
      .filter(line => /^\++ (?:tap_text|tap_desc|fill |set_composer|adb shell input|\S*\/mpa (?:doctor|launch|seed|tap|read|fill|key|screenshot|proof|cleanup)\b)/.test(line))
      .filter(line => !/^\++ adb shell input text (?:\S|'.'|"."|%s)$/.test(line));
    append(`--- driver-transcript.txt (user actions)\n${actions.slice(-60).join('\n').slice(-TRANSCRIPT_TAIL_CHARS)}`);
    const exits = fs.readFileSync(path.join(directory, 'driver-transcript.txt'), 'utf8').split('\n')
      .filter(line => /^\++ (?:timeout \d+s )?adb shell am (?:start|force-stop|kill|broadcast)\b/.test(line));
    if (exits.length) append(`--- driver-transcript.txt (process exits)\n${exits.join('\n').slice(-EXIT_LINES_CHARS)}`);
  }
  const xml = files.filter(file => file.endsWith('.xml') && !priority.includes(file)).slice(-4);
  for (const file of xml) take(file, 2_500);
  for (const file of files) {
    if (xml.includes(file) || priority.includes(file) || !/\.(?:txt|json|xml)$/i.test(file) || SKIPPED_FILES.test(path.basename(file))) continue;
    if (!file.endsWith('.xml') && fs.statSync(path.join(directory, file)).size > SMALL_FILE_BYTES) continue;
    take(file, SMALL_FILE_BYTES);
  }
  return parts.join('\n');
}

function setOutputs(values) {
  const text = Object.entries(values).map(([key, value]) => `${key}=${String(value).replace(/[\r\n]+/g, ' ')}\n`).join('');
  if (process.env.GITHUB_OUTPUT) fs.appendFileSync(process.env.GITHUB_OUTPUT, text);
  else process.stdout.write(text);
}

function requireNumber(env) {
  const number = String(env.PR_NUMBER ?? '').trim();
  if (!/^[1-9][0-9]*$/.test(number)) throw new Error('PR_NUMBER must be a pull request number');
  return number;
}

function requireRepo(env) {
  if (!/^[\w.-]+\/[\w.-]+$/.test(env.REPO ?? '')) throw new Error('REPO must be owner/name');
  return env.REPO;
}

function noProductChange(files, count) {
  if (!Array.isArray(files) || !count || files.length !== count) throw new Error('Incomplete pull request file list');
  const tooling = /^(?:(?:docs|tools|\.github)\/|[^/]+\.md$)/;
  return !coverageGate.changedJourneys('', files).length && files.every(file => typeof file.filename === 'string' && tooling.test(file.filename)
    && (!file.previous_filename || tooling.test(file.previous_filename)));
}

async function preparePick(env) {
  const repo = requireRepo(env);
  const number = requireNumber(env);
  const pr = fetchPr(repo, number);
  if (pr.state !== 'open') throw new Error(`pull request ${number} is not open`);
  const dispatched = env.EVENT_NAME === 'workflow_dispatch';
  const head = dispatched ? pr.head.sha : String(env.EVENT_HEAD_SHA ?? '');
  if (!/^[0-9a-f]{40}$/.test(head)) throw new Error('no head commit to verify');
  if (dispatched && env.GITHUB_SHA !== pr.head.sha) {
    throw new Error(`dispatch this workflow on the pull request branch at its head ${pr.head.sha}: the journeys build the dispatched commit ${env.GITHUB_SHA}`);
  }
  if (pr.head.sha !== head) throw new Error('pull request head moved; a newer run must verify it');
  const files = JSON.parse(gh(['api', '--paginate', '--slurp', `repos/${repo}/pulls/${number}/files?per_page=100`])).flat();
  if (noProductChange(files, pr.changed_files)) {
    const reason = 'No product change. Only documentation or verification tooling changed. No Android journey is scheduled.';
    const mergeBase = fetchMergeBase(repo, pr.base.ref, head);
    console.log(reason);
    setOutputs({ no_product_change: 'true', features: '[]', smoke: 'no', reason, number, head_sha: head, merge_base: mergeBase, change_kind: 'tooling', changed_outcomes: '[]', speed: coverageGate.speedRelevant('', files) ? 'yes' : 'no', visible: 'no', unmapped: '[]', coverage_recorded: 'yes' });
    return null;
  }
  if (pr.head.repo?.full_name !== repo) throw new Error('Product changes from forks cannot be verified with repository secrets');
  const mergeBase = fetchMergeBase(repo, pr.base.ref, head);
  const diff = fetchDiff(repo, number);
  if (!/^diff --git /m.test(diff)) throw new Error('no patch text came back for the pull request');
  const changed = coverageGate.changedJourneys(diff, files);
  const codePlan = coverageGate.planChange(diff, [], files);
  return { repo, number, head, mergeBase, diff, changed, files, codePlan, speed: coverageGate.speedRelevant(diff, files) };
}

async function finishPick(state, env, picked) {
  const plan = coverageGate.planChange(state.diff, picked.changedOutcomes, state.files);
  const selected = includeRequiredJourneys(picked, plan, state.diff, state.changed, state.files);
  const reason = picked.reason || 'Journeys chosen for this change.';
  const harness = selected.harnessSmoke?.length ? ` harness_smoke=${JSON.stringify(selected.harnessSmoke)}` : '';
  const visible = selected.features.length > 0 && isVisibleChange({ diff: state.diff, files: state.files, changeKind: selected.changeKind, changedOutcomes: plan.outcomes });
  const unmapped = coverageGate.uncoveredProductFiles(state.diff, selected.features, state.files);
  console.log(`pstack-verifier pick: PR #${state.number} features=${JSON.stringify(selected.features)} smoke=${selected.smoke} visible=${visible ? 'yes' : 'no'} cap=${selected.features.length}/${coverageGate.MAX_PR_JOURNEYS}${harness} dropped=${JSON.stringify(selected.dropped)} unmapped=${JSON.stringify(unmapped)} reason=${reason}`);
  setOutputs({ runners: JSON.stringify(journeyRunners(selected.features)), features: JSON.stringify(selected.features), smoke: selected.smoke ? 'yes' : 'no', reason, number: state.number, head_sha: state.head, merge_base: state.mergeBase, changed_outcomes: JSON.stringify(plan.outcomes), change_kind: selected.changeKind, speed: state.speed ? 'yes' : 'no', visible: visible ? 'yes' : 'no', unmapped: JSON.stringify(unmapped), coverage_recorded: 'yes' });
}

async function pick(env) {
  const state = await preparePick(env);
  if (!state) return;
  const outcomes = state.codePlan.outcomes;
  await finishPick(state, env, {
    features: [],
    dropped: [],
    changedOutcomes: outcomes,
    changeKind: state.codePlan.product ? 'product' : 'tooling',
    unmapped: false,
    smoke: false,
    reason: outcomes.length
      ? `The feature map maps this change to ${outcomes.length} outcome${outcomes.length === 1 ? '' : 's'}.`
      : 'The feature map maps no outcome to this change.',
  });
}

function ownComments(repo, number) {
  return JSON.parse(gh(['api', '--paginate', '--slurp', `repos/${repo}/issues/${number}/comments?per_page=100`])).flat();
}

function runJobs(repo, runId) {
  const pages = JSON.parse(gh(['api', '--paginate', '--slurp', `repos/${repo}/actions/runs/${runId}/jobs?per_page=100`]));
  return pages.flatMap(page => page.jobs ?? []);
}

function artifactName(feature, runId) {
  return `verify-${feature}-${runId}`;
}

function downloadEvidence(repo, runId, features, root) {
  const found = {};
  for (const feature of features) {
    const dir = path.join(root, 'head', feature);
    try {
      gh(['run', 'download', runId, '-R', repo, '-n', artifactName(feature, runId), '-D', dir]);
      found[feature] = dir;
    } catch {
      found[feature] = null;
    }
  }
  return found;
}

function readSideFiles(directory) {
  const out = { result: null, sourceSha: '' };
  if (!directory) return out;
  let marked = false;
  try {
    marked = fs.readFileSync(path.join(directory, 'failure-class.txt'), 'utf8').trim() === PRODUCT_ASSERTION;
  } catch {}
  try {
    const parsed = JSON.parse(fs.readFileSync(path.join(directory, RESULT_FILE), 'utf8'));
    if (parsed && typeof parsed === 'object' && typeof parsed.passed === 'boolean') {
      out.result = { passed: parsed.passed, productAssertion: parsed.productAssertion === true || marked };
    }
  } catch {}
  if (!out.result && marked) out.result = { passed: false, productAssertion: true };
  try {
    out.sourceSha = fs.readFileSync(path.join(directory, SOURCE_FILE), 'utf8').trim();
  } catch {}
  return out;
}

async function judge(env) {
  if (env.PICK_RESULT !== 'success') throw new Error(`the journey picker ended as ${env.PICK_RESULT || 'unknown'}, so there is no verdict`);
  const repo = requireRepo(env);
  const number = requireNumber(env);
  const sha = String(env.HEAD_SHA ?? '');
  const runId = String(env.RUN_ID ?? '');
  const runUrl = String(env.RUN_URL ?? '');
  if (!/^[0-9a-f]{40}$/.test(sha)) throw new Error('HEAD_SHA must be a full commit sha');
  if (!/^[0-9]+$/.test(runId)) throw new Error('RUN_ID must be a run number');
  if (!/^https:\/\/[^\s<>"]+$/.test(runUrl)) throw new Error('RUN_URL must be an https URL');
  let requested;
  try {
    requested = JSON.parse(env.FEATURES || '[]');
  } catch {
    throw new Error('FEATURES is not JSON');
  }
  const { features } = validateFeatures(requested);
  const smoke = env.SMOKE === 'yes';
  const pr = fetchPr(repo, number);
  if (pr.head.sha !== sha) {
    console.log(`pstack-verifier: head moved from ${sha} to ${pr.head.sha}, a newer run verifies it`);
    return;
  }
  const diff = fetchDiff(repo, number);
  const jobs = runJobs(repo, runId);
  const conclusions = jobConclusions(jobs, features);
  const scratch = fs.mkdtempSync(path.join(os.tmpdir(), 'pstack-verifier-'));
  let featureProof = { accepted: [], errors: [] };
  let red = { journeys: [], url: '', note: 'No journey counts as red on main: the nightly list was not read.' };
  let plan;
  try {
    red = downloadRedOnMain(repo, path.join(scratch, 'red-on-main'));
    const reported = JSON.parse(env.CHANGED_OUTCOMES || 'null');
    plan = coverageGate.planChange(diff, reported);
    for (const name of includeRequiredJourneys({ features }, plan, diff).features) {
      if (!features.includes(name)) featureProof.errors.push(`FEATURE_NOT_EXERCISED: required journey ${name} was not scheduled.`);
    }
    fs.writeFileSync(path.resolve(env.COVERAGE_REPORT ?? 'feature-coverage.json'), JSON.stringify({ sha, plan, ...featureProof }, null, 2));
  } finally {
    fs.rmSync(scratch, { recursive: true, force: true });
  }
  const ruled = applyRules({
    features, conclusions, notDrivenReason: env.PICK_REASON, smoke, featureProof,
    redOnMain: red.journeys, redOnMainUrl: red.url, redOnMainNote: red.note,
    direct: coverageGate.selectionForChange(diff).direct,
    speed: { required: String(env.SPEED_REQUIRED ?? '') === 'yes', result: String(env.SPEED_RESULT ?? '') },
    coverage: coverageSelection(env),
  });
  const current = fetchPr(repo, number).head.sha;
  if (current !== sha) {
    console.log(`pstack-verifier: head moved to ${current} while judging, dropping this verdict`);
    return;
  }
  const visible = String(env.VISIBLE ?? '') === 'yes' && features.length > 0;
  const videos = visible ? videoLinks({ features, runId, runUrl, artifacts: runArtifacts(repo, runId) }) : [];
  const body = buildComment({ sha, verdict: ruled.verdict, summary: VERDICT_SUMMARY, journeys: ruled.journeys, notes: ruled.notes, runUrl, videos });
  if (env.GITHUB_STEP_SUMMARY) fs.appendFileSync(env.GITHUB_STEP_SUMMARY, `${body}\n`);
  if (env.VERIFIER_DRY) {
    process.stdout.write(`${body}\n`);
  } else {
    const existing = findOwnComment(ownComments(repo, number), sha);
    if (existing) gh(['api', '-X', 'PATCH', `repos/${repo}/issues/comments/${existing.id}`, '-F', 'body=@-'], body);
    else gh(['api', '-X', 'POST', `repos/${repo}/issues/${number}/comments`, '-F', 'body=@-'], body);
  }
  setOutputs({ verdict: ruled.verdict });
  console.log(`pstack-verifier: ${ruled.verdict} @ ${sha}`);
  if (ruled.verdict === 'FAIL') process.exitCode = 1;
}

module.exports = {
  ALLOWLIST, MARKER_PREFIX, VERDICTS, SMOKE_JOURNEY, PRODUCT_ASSERTION, VERDICT_SUMMARY,
  RESULT_FILE, escapeText, validateFeatures, applyRules, uncovered_gate, uncoveredReason, coverageSelection, parentResult, buildComment,
  saysBug, loadTicketTitles, isBugFix, isVisibleChange, noProductChange,
  artifactName, videoArtifactName, runArtifacts, videoLinks, readSideFiles, fetchMergeBase, findOwnComment, jobConclusions, doneWhen, journeyEvidence, includeRequiredJourneys, journeyRunners,
  redJourneys, writeRedJourneys, latestNightlyRun, downloadRedOnMain,
};

if (require.main === module) {
  const commands = { pick, judge, nightly, 'red-journeys': redOnMainReport };
  const command = commands[process.argv[2]];
  if (!command) {
    console.error('Usage: verifier.cjs pick|judge|nightly|red-journeys');
    process.exit(64);
  }
  command(process.env).catch(error => {
    console.error(`pstack-verifier ${process.argv[2]}: ${error.message}`);
    process.exit(1);
  });
}
