const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { spawnSync } = require('node:child_process');
const gate = require('../.github/scripts/pstack-verifier/coverage.cjs');
const verifier = require('../.github/scripts/pstack-verifier/verifier.cjs');

const root = path.join(__dirname, '..');
const sha = 'a'.repeat(40);
const COVERED = { unmapped: [] };
const read = file => fs.readFileSync(path.join(root, file), 'utf8');
const tool = path.join(root, '.github/scripts/pstack-verifier/coverage.cjs');
const productDiff = (file, text) => `diff --git a/app/src/main/${file} b/app/src/main/${file}\n--- a/app/src/main/${file}\n+++ b/app/src/main/${file}\n@@ -1 +1 @@\n-old\n+${text}\n`;

function mockPickerGithub(file) {
  fs.writeFileSync(file, `#!${process.execPath}
const assert = require('node:assert/strict');
const fs = require('node:fs');
const args = process.argv.slice(2);
const pull = 'repos/example/repo/pulls/' + process.env.PR_NUMBER;
const diff = fs.readFileSync(process.env.FIXTURE_DIFF, 'utf8');
const files = [...diff.matchAll(/^diff --git a\\/.+ b\\/(.+)$/gm)].map(([, filename]) => ({ filename }));
if (args.includes('Accept: application/vnd.github.diff')) {
  assert.deepEqual(args, ['api', pull, '-H', 'Accept: application/vnd.github.diff']);
  process.stdout.write(diff);
} else if (args.at(-1).includes('/files?')) {
  assert.deepEqual(args, ['api', '--paginate', '--slurp', pull + '/files?per_page=100']);
  console.log(JSON.stringify([files]));
} else if (args[1].includes('/compare/')) {
  assert.deepEqual(args, ['api', 'repos/example/repo/compare/main...' + process.env.EVENT_HEAD_SHA]);
  console.log(JSON.stringify({ merge_base_commit: { sha: 'b'.repeat(40) } }));
} else {
  assert.deepEqual(args, ['api', pull]);
  console.log(JSON.stringify({ number: Number(process.env.PR_NUMBER), state: 'open', changed_files: files.length,
    head: { sha: process.env.EVENT_HEAD_SHA, repo: { full_name: 'example/repo' } }, base: { ref: 'main' } }));
}
`, { mode: 0o755 });
}

for (const [pr, outcome] of [[380, 'chat-search.open'], [376, 'snippets.save-reuse-delete'], [373, 'ai.switch'], [377, 'ai.usage'], [378, 'skills.pills'], [379, 'chat-table.expand'], [381, 'claude.clear-ranking']]) {
  test(`real PR #${pr} fails a pass while a changed product file went unexercised`, () => {
    const fixture = JSON.parse(read(`tools/fixtures/feature-coverage/pr-${pr}.json`));
    const diff = read(`tools/fixtures/feature-coverage/pr-${pr}.diff`);
    const features = [...fixture.verifierBody.matchAll(/^- `([^`]+)` parent: .+, head: passed$/gm)].map(match => match[1]);
    if (pr === 380) assert.ok(features.includes('session-reader.md'));
    if (pr === 376) assert.ok(features.includes('native-skills.md'));
    assert.match(fixture.verifierBody, /^pstack-verifier: PASS\+NOTES/);
    assert.ok(fixture.verifierBody.includes(fixture.headSha));
    const plan = gate.planChange(diff, []);
    assert.ok(plan.outcomes.includes(outcome));
    const conclusions = Object.fromEntries(features.map(feature => [feature, 'success']));
    const unmapped = gate.uncoveredProductFiles(diff, features);
    const args = { features, conclusions, coverage: { unmapped } };
    const expected = unmapped.length ? 'FAIL' : 'PASS';
    assert.equal(verifier.applyRules(args).verdict, expected);
    const featureProof = gate.featureErrors({ plan, conclusions, sha: fixture.headSha });
    const ruled = verifier.applyRules({ ...args, featureProof });
    assert.equal(ruled.verdict, expected);
    assert.match(ruled.notes.join('\n'), new RegExp(`FEATURE_NOT_EXERCISED: ${outcome}`));
    for (const file of unmapped) assert.ok(ruled.notes.join('\n').includes(file), file);
  });
}

test('PR #376 unreachable Snippets row fails a pass while its changed store went unexercised', () => {
  const fixture = JSON.parse(read('tools/fixtures/feature-coverage/pr-376.json'));
  assert.match(fixture.unreachableBody, /^pstack-verifier: FAIL/);
  const features = [...fixture.unreachableBody.matchAll(/^- `([^`]+)` parent: .+, head: passed$/gm)].map(match => match[1]);
  assert.deepEqual(new Set(features), new Set(['native-skills.md', 'session-reader.md']));
  const conclusions = Object.fromEntries(features.map(feature => [feature, 'success']));
  const diff = read('tools/fixtures/feature-coverage/pr-376.diff');
  const plan = gate.planChange(diff, []);
  const featureProof = gate.featureErrors({ plan, conclusions, sha });
  const unmapped = gate.uncoveredProductFiles(diff, features);
  assert.deepEqual(unmapped, ['app/src/main/java/dev/multiprompt/companion/data/SnippetStore.kt']);
  const ruled = verifier.applyRules({ coverage: { unmapped }, modelVerdict: 'PASS', features, conclusions, featureProof });
  assert.equal(ruled.verdict, 'FAIL');
  assert.match(ruled.notes.join('\n'), /FEATURE_NOT_EXERCISED: snippets\.save-reuse-delete/);
  assert.match(ruled.notes.join('\n'), /data\/SnippetStore\.kt/);
  assert.match(featureProof.errors.join(' '), /snippets.save-reuse-delete/);
});

test('unknown product changes fail closed and cannot be called tooling', () => {
  const diff = productDiff('new-feature.kt', 'a new feature');
  const plan = gate.planChange(diff, []);
  assert.equal(plan.product, true);
  assert.match(gate.featureErrors({ plan, sha }).errors.join('\n'), /FEATURE_UNMAPPED/);
  assert.throws(() => gate.planChange(diff, ['unmapped']), /FEATURE_UNMAPPED/);
  assert.throws(() => gate.planChange(diff, null), /FEATURE_UNMAPPED/);
});

test('only product additions and removals identify outcomes, not test code or patch context', () => {
  const diff = 'diff --git a/app/src/test/ChatFindTest.kt b/app/src/test/ChatFindTest.kt\n+ChatFind\n';
  assert.deepEqual(gate.changedOutcomes(diff), []);
  assert.deepEqual(gate.changedOutcomes(productDiff('ui/Example.kt', 'nothing').replace('-old', ' ChatFind\n-old')), []);
  assert.ok(gate.changedOutcomes(productDiff('ui/Example.kt', 'nothing').replace('-old', '-ChatFind')).includes('chat-search.open'));
});

test('shared reader paths and edited recipes map to outcomes by rule, not by content or guess', () => {
  const diff = (files, text = 'def live_session(): pass') => files.map(file => `diff --git a/${file} b/${file}\n--- a/${file}\n+++ b/${file}\n@@ -1 +1 @@\n-old\n+${text}\n`).join('');
  const readerFiles = [
    'app/src/main/assets/chat_history_reader.py',
    'app/src/main/assets/chat_history_reader.sha',
    'tools/vendor/chat-reader/tools/version-stamp.mjs',
    'tools/sync-chat-reader.sh',
  ];
  assert.deepEqual(gate.pathOutcomes(diff(readerFiles)), ['codex.transcript', 'reader.host-restart']);
  assert.deepEqual(gate.changedOutcomes(diff(readerFiles)), ['codex.transcript', 'reader.host-restart']);
  assert.deepEqual(gate.pathOutcomes(diff(['app/src/main/assets/other.py'])), []);
  const recipe = diff([`${gate.REGISTRY_PATH}/snippets.md`], 'Drive the registered journey');
  assert.deepEqual(gate.recipeOutcomes(recipe), gate.registry.journeys['snippets.md'].outcomes);
  assert.deepEqual(gate.changedOutcomes(recipe), gate.registry.journeys['snippets.md'].outcomes);
  assert.deepEqual(gate.changedOutcomes(productDiff('java/dev/multiprompt/companion/ui/BrandNewThing.kt', 'brandNewThing()')), []);
  assert.deepEqual(gate.planChange(diff(readerFiles), []).outcomes, ['codex.transcript', 'reader.host-restart']);
  assert.equal(gate.planChange(diff(readerFiles), []).product, true);
  assert.equal(gate.planChange(diff(['tools/vendor/chat-reader/tools/version-stamp.mjs']), []).product, false);
});

test('native-skills smoke does not cover /clear and name-first ranking', () => {
  const plan = gate.planChange(productDiff('skills/NativeSkills.kt', '"/clear"'), []);
  assert.ok(plan.outcomes.includes('claude.clear-ranking'));
  const featureProof = gate.featureErrors({ plan, conclusions: { 'native-skills.md': 'success' }, sha });
  assert.match(featureProof.errors.join('\n'), /FEATURE_NOT_EXERCISED: claude.clear-ranking/);
  const ruled = verifier.applyRules({ coverage: COVERED, features: ['native-skills.md'], conclusions: { 'native-skills.md': 'success' }, smoke: true, featureProof });
  assert.equal(ruled.verdict, 'PASS+NOTES');
  assert.match(ruled.notes.join('\n'), /FEATURE_NOT_EXERCISED: claude.clear-ranking/);
});

function withProof(run) {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'feature-proof-'));
  const outcome = 'reader.send-enter-interrupt';
  const journey = 'session-reader.md';
  const claim = {
    outcome, journey,
    action: { file: 'driver-transcript.txt', quote: '+ tap_desc Send prompt' },
    result: { file: 'send-result.xml', quote: 'VERIFY_RECEIVED:VERIFY_SENT_528' },
    sideEffect: { file: 'receipts.txt', quote: 'VERIFY_RECEIVED:VERIFY_SENT_528' },
  };
  fs.writeFileSync(path.join(directory, 'app-source-sha.txt'), sha);
  fs.writeFileSync(path.join(directory, claim.action.file), `${claim.action.quote}\n`);
  fs.writeFileSync(path.join(directory, claim.result.file), `<node text="${claim.result.quote}"/>`);
  fs.writeFileSync(path.join(directory, claim.sideEffect.file), `${claim.sideEffect.quote}\n`);
  const args = { plan: { product: true, outcomes: [outcome] }, coverage: [claim], directories: { [journey]: directory }, conclusions: { [journey]: 'success' }, sha };
  try { run(args, directory); } finally { fs.rmSync(directory, { recursive: true, force: true }); }
}

test('matching successful proof requires action, resulting UI, independent receipt and exact head SHA', () => {
  withProof(args => {
    const proof = gate.featureErrors(args);
    assert.deepEqual(proof.errors, []);
    assert.equal(proof.accepted[0].sha, sha);
    assert.equal(verifier.applyRules({ coverage: COVERED, modelVerdict: 'PASS', features: ['session-reader.md'], conclusions: args.conclusions, featureProof: proof }).verdict, 'PASS');
  });
});

test('signed journey evidence uses the same exact-SHA action and result gate as debug evidence', () => {
  for (const [journey, entry] of Object.entries(gate.registry.journeys)) {
    if (entry.runner.kind !== 'signed') continue;
    withProof((args, directory) => {
      const outcome = entry.outcomes[0];
      args.plan.outcomes = [outcome];
      args.coverage[0] = { ...args.coverage[0], outcome, journey };
      args.directories = { [journey]: directory };
      args.conclusions = { [journey]: 'success' };
      assert.equal(gate.featureErrors(args).accepted[0]?.journey, journey);
      args.conclusions[journey] = 'failure';
      assert.match(gate.featureErrors(args).errors.join('\n'), /no matching successful/);
    });
  }
});

test('PR #391 reader lifecycle exposes citable actions, resumed UI and independent host counts', () => {
  const fixture = JSON.parse(read('tools/fixtures/feature-coverage/pr-391-reader.json'));
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'reader-lifecycle-proof-'));
  const claim = fixture.coverage;
  try {
    for (const [name, text] of Object.entries(fixture.files)) fs.writeFileSync(path.join(directory, name), text);
    const priority = gate.registry.journeys[claim.journey].evidence;
    for (const file of ['reader-ui.json', 'hax-hidden-before.json', 'hax-hidden-after.json', 'hax-resumed.json', 'reader-second-close-receipt.txt']) {
      assert.ok(Object.hasOwn(priority, file), `${file} must reach the independent judge`);
    }
    const evidence = verifier.journeyEvidence(directory, claim.journey);
    for (const ref of [claim.action, claim.result, claim.sideEffect]) assert.ok(evidence.includes(ref.quote), ref.file);
    const args = {
      plan: { product: true, outcomes: [claim.outcome] }, coverage: [claim],
      directories: { [claim.journey]: directory }, conclusions: { [claim.journey]: 'success' }, sha: fixture.sha,
    };
    const proof = gate.featureErrors(args);
    assert.deepEqual(proof.errors, []);
    assert.equal(proof.accepted[0].outcome, 'reader.lifecycle');
    fs.writeFileSync(path.join(directory, 'hax-hidden-result.txt'), 'READER_HIDDEN_OK: counts unchanged');
    args.coverage = [{ ...claim, sideEffect: { file: 'hax-hidden-result.txt', quote: 'READER_HIDDEN_OK: counts unchanged' } }];
    assert.equal(gate.featureErrors(args).errors.length, 1);
  } finally { fs.rmSync(directory, { recursive: true, force: true }); }
});

test('PR #391 session-reader citations match multiline UI text and independent receipts verbatim', () => {
  const fixture = JSON.parse(read('tools/fixtures/feature-coverage/pr-391-session-reader.json'));
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'session-reader-proof-'));
  const claim = fixture.coverage;
  try {
    for (const [name, text] of Object.entries(fixture.files)) fs.writeFileSync(path.join(directory, name), text);
    const catalog = gate.catalog();
    const evidence = verifier.journeyEvidence(directory, claim.journey);
    for (const ref of [claim.action, claim.result, claim.sideEffect]) {
      assert.ok(catalog.includes(ref.file), `${ref.file} needs an outcome citation`);
      assert.ok(evidence.includes(ref.quote), ref.file);
    }
    for (const marker of ['VERIFY_RECEIVED:VERIFY_SENT_528', 'VERIFY_ENTER_528', 'VERIFY_INTERRUPTED_528']) {
      assert.ok(catalog.includes(marker), `${marker} needs a literal outcome citation`);
    }
    const args = {
      plan: { product: true, outcomes: [claim.outcome] }, coverage: [claim],
      directories: { [claim.journey]: directory }, conclusions: { [claim.journey]: 'success' }, sha: fixture.sha,
    };
    assert.deepEqual(gate.featureErrors(args).errors, []);
    args.coverage = [{ ...claim, result: { ...claim.result, quote: 'text="VERIFY_INTERRUPTED_528"' } }];
    assert.equal(gate.featureErrors(args).errors.length, 1);
  } finally { fs.rmSync(directory, { recursive: true, force: true }); }
});

test('missing, fabricated, stale, cross-journey and unretained proof is reported while only a failed journey fails', () => {
  const mutations = [
    args => { args.coverage = []; },
    args => { args.coverage[0].journey = 'native-skills.md'; },
    args => { args.coverage[0].action.quote = 'an invented action'; },
    args => { args.coverage[0].result.quote = 'an invented result'; },
    args => { delete args.coverage[0].sideEffect; },
    args => { args.coverage[0].sideEffect = args.coverage[0].action; },
    args => { args.coverage[0].result = args.coverage[0].action; },
    args => { args.sha = 'b'.repeat(40); },
    args => { args.conclusions['session-reader.md'] = 'failure'; },
    args => { args.directories = {}; },
    (args, directory) => { fs.unlinkSync(path.join(directory, 'send-result.xml')); },
    args => { args.coverage[0].action.file = '../outside.txt'; },
    args => { args.coverage[0].action.quote = 'tap'; },
  ];
  for (const mutate of mutations) withProof((args, directory) => {
    mutate(args, directory);
    const featureProof = gate.featureErrors(args);
    assert.equal(featureProof.errors.length, 1, mutate.toString());
    const ruled = verifier.applyRules({ coverage: COVERED, modelVerdict: 'PASS', features: ['session-reader.md'], conclusions: args.conclusions, featureProof });
    assert.equal(ruled.verdict, args.conclusions['session-reader.md'] === 'success' ? 'PASS' : 'FAIL', mutate.toString());
    assert.ok(ruled.notes.includes(featureProof.errors[0]), mutate.toString());
  });
});

test('tooling-only work needs no Android feature proof or artificial failing parent', () => {
  const diff = 'diff --git a/tools/check.js b/tools/check.js\n+new check\n';
  const plan = gate.planChange(diff, []);
  assert.equal(plan.product, false);
  assert.deepEqual(gate.featureErrors({ plan, sha }).errors, []);
});

test('chat search changes require their own phone journey even when the model omits it', () => {
  const outcome = 'chat-search.open';
  const journey = 'chat-search.md';
  assert.equal(gate.baseline[outcome], undefined);
  assert.equal(gate.registry.outcomes[outcome].journey, journey);
  assert.ok(gate.debugJourneys.includes(journey));
  const diffs = [read('tools/fixtures/feature-coverage/pr-380.diff'), ...[
    ['ui/ChatFind.kt', 'ChatFind'],
    ['ui/ChatFindMarks.kt', 'marking('],
    ['ui/ChatHistoryList.kt', 'findQuery'],
    ['ui/MultipromptApp.kt', 'ReaderSearchBar'],
    ['ui/MultipromptApp.kt', 'Search in chat'],
    ['ui/MultipromptApp.kt', 'searchIndex'],
  ].map(([file, text]) => productDiff(file, text))];
  for (const diff of diffs) {
    const plan = gate.planChange(diff, []);
    assert.ok(plan.outcomes.includes(outcome));
    for (const features of [[], ['native-skills.md', 'session-reader.md', 'terminal.md']]) {
      const picked = verifier.includeRequiredJourneys({ features, dropped: [], smoke: true }, plan);
      assert.ok(picked.features.includes(journey));
      assert.equal(picked.smoke, false);
    }
    const proof = gate.featureErrors({ plan, sha, conclusions: { 'session-reader.md': 'success' } });
    assert.match(proof.errors.join('\n'), /FEATURE_NOT_EXERCISED: chat-search.open/);
  }
});

for (const journey of ['chat-search.md', 'sessions.md']) test(`the real picker schedules changed ${journey} for a tooling-only PR`, () => {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'search-recipe-pick-'));
  try {
    const diff = path.join(directory, 'recipe.diff');
    fs.writeFileSync(diff, `diff --git a/${gate.REGISTRY_PATH}/${journey} b/${gate.REGISTRY_PATH}/${journey}\n+Drive the registered journey\n`);
    const gh = path.join(directory, 'gh');
    mockPickerGithub(gh);
    const stub = path.join(directory, 'model.cjs');
    fs.writeFileSync(stub, `global.fetch=async()=>({status:200,ok:true,json:async()=>({choices:[{finish_reason:'stop',message:{content:JSON.stringify({features:JSON.parse(process.env.MODEL_FEATURES),changed_outcomes:[],change_kind:'tooling',reason:'Tooling only.'})}}]})});`);
    for (const features of [[], ['native-skills.md', 'session-reader.md', 'terminal.md']]) {
      const output = path.join(directory, 'outputs');
      fs.writeFileSync(output, '');
      const result = spawnSync(process.execPath, [path.join(root, '.github/scripts/pstack-verifier/verifier.cjs'), 'pick'], {
        cwd: root,
        encoding: 'utf8',
        env: {
          ...process.env,
          PATH: `${directory}:${process.env.PATH}`,
          NODE_OPTIONS: `--require=${stub}`,
          REPO: 'example/repo',
          PR_NUMBER: '397',
          EVENT_HEAD_SHA: sha,
          FIXTURE_DIFF: diff,
          MODEL_FEATURES: JSON.stringify(features),
          GITHUB_OUTPUT: output,
        },
      });
      assert.equal(result.status, 0, result.stderr);
      const values = fs.readFileSync(output, 'utf8');
      const selected = JSON.parse(values.match(/^features=(.+)$/m)[1]);
      assert.equal(selected[0], journey, values);
      assert.match(values, /^smoke=no$/m);
      assert.deepEqual(JSON.parse(values.match(/^changed_outcomes=(.+)$/m)[1]), gate.registry.journeys[journey].outcomes);
    }
  } finally { fs.rmSync(directory, { recursive: true, force: true }); }
});

test('the real picker corrects outcome IDs once and keeps the code-mapped outcomes', () => {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'outcome-pick-'));
  try {
    mockPickerGithub(path.join(directory, 'gh'));
    const diff = path.join(directory, 'change.diff');
    fs.writeFileSync(diff, productDiff('assets/chat_history_reader.py', 'hosted_claude_transcript_sid'));
    const stub = path.join(directory, 'model.cjs');
    fs.writeFileSync(stub, `let calls=0;global.fetch=async(url,options)=>{require('node:fs').appendFileSync(process.env.REQUEST_FILE,options.body+'\\n');const id=calls++===0?process.env.FIRST_OUTCOME:'reader.host-restart';return {status:200,ok:true,json:async()=>({choices:[{finish_reason:'stop',message:{content:JSON.stringify({features:['host-restart.md'],changed_outcomes:[id],change_kind:'bug',reason:'Follow the live native Claude transcript.'})}}]})}};`);
    const output = path.join(directory, 'output');
    const request = path.join(directory, 'request');
    const run = spawnSync(process.execPath, [path.join(root, '.github/scripts/pstack-verifier/verifier.cjs'), 'pick'], {
      cwd: root, encoding: 'utf8', env: {
        ...process.env, PATH: `${directory}:${process.env.PATH}`, NODE_OPTIONS: `--require=${stub}`,
        REPO: 'example/repo', PR_NUMBER: '425', EVENT_HEAD_SHA: sha,
        FIXTURE_DIFF: diff, GITHUB_OUTPUT: output, REQUEST_FILE: request, FIRST_OUTCOME: 'host-restart.md',
      },
    });
    const requests = fs.readFileSync(request, 'utf8').trim().split('\n').map(JSON.parse);
    assert.equal(run.status, 0, run.stderr);
    assert.equal(requests.length, 2);
    assert.match(run.stderr, /FEATURE_UNMAPPED.*host-restart\.md/);
    assert.match(run.stderr, /Follow the live native Claude transcript/);
    assert.match(requests[1].messages[1].content, /Your previous answer was invalid: FEATURE_UNMAPPED/);
    assert.match(requests[1].messages[1].content, /report \["unmapped"\]/);
    assert.match(fs.readFileSync(output, 'utf8'), /^changed_outcomes=\["reader.host-restart","codex.transcript"\]$/m);
  } finally { fs.rmSync(directory, { recursive: true, force: true }); }
});

test('the real picker maps the PR #425 shared-reader files by rule and survives an unmapped answer', () => {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'shared-reader-pick-'));
  try {
    mockPickerGithub(path.join(directory, 'gh'));
    const diff = path.join(directory, 'change.diff');
    const files = [
      'app/src/main/assets/chat_history_reader.py',
      'app/src/main/assets/chat_history_reader.sha',
      'tools/sync-chat-reader.sh',
      'tools/check-canonical-chat-reader.sh',
      'tools/vendor/chat-reader/SHA256SUMS',
      'tools/vendor/chat-reader/tools/version-stamp.mjs',
      'tools/pstack-verifier.test.js',
    ];
    fs.writeFileSync(diff, files.map(file => `diff --git a/${file} b/${file}\n--- a/${file}\n+++ b/${file}\n@@ -1 +1 @@\n-old\n+def live_session(): pass\n`).join(''));
    const stub = path.join(directory, 'model.cjs');
    fs.writeFileSync(stub, `global.fetch=async(url,options)=>{require('node:fs').appendFileSync(process.env.REQUEST_FILE,options.body+'\\n');return {status:200,ok:true,json:async()=>({choices:[{finish_reason:'stop',message:{content:JSON.stringify({features:['host-restart.md'],changed_outcomes:['reader.host-restart','unmapped'],change_kind:'bug',reason:'Shared chat reader change.'})}}]})}};`);
    const output = path.join(directory, 'output');
    const request = path.join(directory, 'request');
    const run = spawnSync(process.execPath, [path.join(root, '.github/scripts/pstack-verifier/verifier.cjs'), 'pick'], {
      cwd: root, encoding: 'utf8', env: {
        ...process.env, PATH: `${directory}:${process.env.PATH}`, NODE_OPTIONS: `--require=${stub}`,
        REPO: 'example/repo', PR_NUMBER: '425', EVENT_HEAD_SHA: sha,
        FIXTURE_DIFF: diff, GITHUB_OUTPUT: output, REQUEST_FILE: request,
      },
    });
    assert.equal(run.status, 0, run.stderr);
    assert.equal(fs.readFileSync(request, 'utf8').trim().split('\n').length, 1);
    const values = fs.readFileSync(output, 'utf8');
    assert.deepEqual(JSON.parse(values.match(/^changed_outcomes=(.+)$/m)[1]), ['codex.transcript', 'reader.host-restart']);
    assert.deepEqual(JSON.parse(values.match(/^features=(.+)$/m)[1]), ['chat-codex.md', 'host-restart.md']);
    assert.match(run.stderr, /the model also answered unmapped; the 2 code-mapped outcome\(s\) stand/);
    assert.doesNotMatch(values, /changed_outcomes=\[[^\n]*"unmapped"/);
  } finally { fs.rmSync(directory, { recursive: true, force: true }); }
});

test('the real picker still fails a genuinely unmapped product file', () => {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'unmapped-product-pick-'));
  try {
    mockPickerGithub(path.join(directory, 'gh'));
    const diff = path.join(directory, 'change.diff');
    fs.writeFileSync(diff, productDiff('java/dev/multiprompt/companion/ui/BrandNewThing.kt', 'brandNewThing()'));
    const stub = path.join(directory, 'model.cjs');
    fs.writeFileSync(stub, `global.fetch=async(url,options)=>{require('node:fs').appendFileSync(process.env.REQUEST_FILE,options.body+'\\n');return {status:200,ok:true,json:async()=>({choices:[{finish_reason:'stop',message:{content:JSON.stringify({features:[],changed_outcomes:['unmapped'],change_kind:'product',reason:'No registered outcome covers BrandNewThing.'})}}]})}};`);
    const output = path.join(directory, 'output');
    const request = path.join(directory, 'request');
    const run = spawnSync(process.execPath, [path.join(root, '.github/scripts/pstack-verifier/verifier.cjs'), 'pick'], {
      cwd: root, encoding: 'utf8', env: {
        ...process.env, PATH: `${directory}:${process.env.PATH}`, NODE_OPTIONS: `--require=${stub}`,
        REPO: 'example/repo', PR_NUMBER: '449', EVENT_HEAD_SHA: sha,
        FIXTURE_DIFF: diff, GITHUB_OUTPUT: output, REQUEST_FILE: request,
      },
    });
    assert.equal(run.status, 1);
    assert.equal(fs.readFileSync(request, 'utf8').trim().split('\n').length, 1);
    assert.match(run.stderr, /FEATURE_UNMAPPED.*unmapped.*No registered outcome covers BrandNewThing/s);
    assert.equal(fs.existsSync(output), false);
  } finally { fs.rmSync(directory, { recursive: true, force: true }); }
});

test('the real picker reserves changed signed recipes and drivers before consulting the model', () => {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'signed-journey-pick-'));
  try {
    mockPickerGithub(path.join(directory, 'gh'));
    const diff = path.join(directory, 'change.diff');
    const stub = path.join(directory, 'model.cjs');
    fs.writeFileSync(stub, `global.fetch=async(url,options)=>{require('node:fs').writeFileSync(process.env.REQUEST_FILE,options.body);return {status:200,ok:true,json:async()=>({choices:[{finish_reason:'stop',message:{content:JSON.stringify({features:['native-skills.md'],changed_outcomes:[],change_kind:'tooling',reason:'Model omitted changed drivers.'})}}]})}};`);
    const files = [`${gate.REGISTRY_PATH}/session-pins.md`, 'tools/session-gestures/drive.py'];
    for (const paths of [files, [...files, `${gate.REGISTRY_PATH}/hosts.md`]]) {
      fs.writeFileSync(diff, paths.map(file => `diff --git a/${file} b/${file}\n+changed\n`).join(''));
      const output = path.join(directory, `outputs-${paths.length}`);
      const request = path.join(directory, `request-${paths.length}`);
      const run = spawnSync(process.execPath, [path.join(root, '.github/scripts/pstack-verifier/verifier.cjs'), 'pick'], {
        cwd: root, encoding: 'utf8', env: {
          ...process.env, PATH: `${directory}:${process.env.PATH}`, NODE_OPTIONS: `--require=${stub}`,
          REPO: 'example/repo', PR_NUMBER: '481', EVENT_HEAD_SHA: sha,
          FIXTURE_DIFF: diff, GITHUB_OUTPUT: output, REQUEST_FILE: request,
        },
      });
      assert.equal(run.status, 0, run.stderr);
      const values = fs.readFileSync(output, 'utf8');
      const selected = JSON.parse(values.match(/^features=(.+)$/m)[1]);
      assert.deepEqual(selected.sort(), (paths.length === 3
        ? ['hosts.md', 'session-gestures.md', 'session-pins.md', 'session-summaries.md']
        : ['session-gestures.md', 'session-pins.md', 'session-summaries.md']).sort());
      const prompt = JSON.parse(fs.readFileSync(request, 'utf8')).messages[1].content;
      const recipes = JSON.parse(prompt.split('\n')[0].split(': ')[1]);
      assert.ok(recipes.includes('session-pins.md'));
      assert.equal(recipes.includes('hosts.md'), paths.length === 3);
      assert.match(prompt, /Required candidates \(rank repro first, then relevant guards\):/);
      assert.match(prompt, /session-summaries\.md/);
      const runners = JSON.parse(values.match(/^runners=(.+)$/m)[1]);
      assert.equal(runners['session-pins.md'].feature, 'session-favorites.md');
      assert.equal(runners['session-pins.md'].pins_scroll, true);
      assert.equal(runners['session-pins.md'].candidate, true);
    }
  } finally { fs.rmSync(directory, { recursive: true, force: true }); }
});

test('the ratchet tracks exact IDs, not the number of missing journeys', () => {
  assert.deepEqual(gate.validateRegistry(), []);
  const changed = structuredClone(gate.registry);
  const gaps = structuredClone(gate.baseline);
  delete changed.outcomes['chat-search.open'];
  delete gaps['chat-search.open'];
  changed.outcomes['brand-new.feature'] = { description: 'New behavior', journey: null, sideEffect: false, match: [] };
  assert.match(gate.validateRegistry(changed, gaps).join('\n'), /FEATURE_COVERAGE_RATCHET: new uncovered outcome brand-new.feature/);
  gaps['brand-new.feature'] = { cleanupTicket: 'SOFT-2531' };
  assert.match(gate.ratchetErrors(gate.baseline, gaps).join('\n'), /brand-new.feature/);
  assert.deepEqual(gate.ratchetErrors(gate.baseline, {}), []);
});

test('a journey drive budget must be a whole number of minutes within an hour', () => {
  for (const driveMinutes of [0, 4, 61, 1.5, '35', null]) {
    const changed = structuredClone(gate.registry);
    changed.journeys['native-skills.md'].runner.driveMinutes = driveMinutes;
    assert.match(gate.validateRegistry(changed).join('\n'), /Journey native-skills\.md driveMinutes must be a whole number of minutes from 5 to 60/, String(driveMinutes));
  }
  const changed = structuredClone(gate.registry);
  changed.journeys['native-skills.md'].runner.driveMinutes = 35;
  assert.deepEqual(gate.validateRegistry(changed), []);
});

test('priority evidence paths and per-file limits fit the journey budget', () => {
  for (const evidence of ['receipts.txt', ['proof.txt'], { '../secret.txt': 1500 }, { '/secret.txt': 1500 }, { 'proof.png': 1500 },
    { 'proof.json': 0 }, { 'proof.json': 6001 }, { 'proof.json': 1.5 }, { 'proof.json': '1500' },
    { 'one.json': 6000, 'two.json': 6000, 'three.json': 1 }, Object.fromEntries(Array.from({ length: 9 }, (_, n) => [`proof-${n}.json`, 1]))]) {
    const changed = structuredClone(gate.registry);
    changed.journeys['chat-queued.md'].evidence = evidence;
    assert.match(gate.validateRegistry(changed).join('\n'), /evidence must map at most eight artifact text filenames to character limits/);
  }
});

test('Claude menu changes and the extended recipe schedule native-skills through verify.yml', () => {
  for (const text of ['ReaderMenuPage.MODEL -> {', 'Use Claude Opus',
    'Set effort: max', 'Open model picker (/model)', 'HostChange.OPUS', 'attachMenuSection = null']) {
    const diff = productDiff('java/dev/multiprompt/companion/ui/MultipromptApp.kt', text);
    const plan = gate.planChange(diff, []);
    assert.ok(plan.outcomes.includes('claude.skills-model-effort'), text);
    const selected = verifier.includeRequiredJourneys({ features: [], dropped: [], smoke: true }, plan, diff);
    assert.ok(selected.features.includes('native-skills.md'), text);
    assert.equal(selected.smoke, false);
  }
  const recipe = `${gate.REGISTRY_PATH}/native-skills.md`;
  const diff = `diff --git a/${recipe} b/${recipe}\n--- a/${recipe}\n+++ b/${recipe}\n@@ -1 +1 @@\n-old\n+Extended menu journey\n`;
  const selected = verifier.includeRequiredJourneys({ features: [], dropped: [], smoke: true }, { outcomes: [] }, diff);
  assert.deepEqual(selected.features, ['native-skills.md']);
  assert.equal(gate.registry.journeys[selected.features[0]].runner.workflow, 'verify.yml');
});

test('every recipe is registered and generated index and dispatch choices cannot drift', () => {
  const recipes = fs.readdirSync(path.join(root, gate.REGISTRY_PATH)).filter(name => name.endsWith('.md') && name !== 'README.md');
  assert.deepEqual(recipes.sort(), Object.keys(gate.registry.journeys).sort());
  assert.equal(read(`${gate.REGISTRY_PATH}/README.md`), gate.renderIndex());
  const workflow = read('.github/workflows/verify.yml');
  assert.equal(workflow, gate.renderWorkflow(workflow));
  assert.notEqual(workflow.replace('          - hosts.md\n', ''), gate.renderWorkflow(workflow.replace('          - hosts.md\n', '')));
  const run = spawnSync(process.execPath, [tool, 'check'], { cwd: root, encoding: 'utf8' });
  assert.equal(run.status, 0, run.stderr);
});

test('signed, dedicated and manual recipes stay visible without entering the debug picker', () => {
  for (const name of ['robot-faces.md', 'session-settings.md', 'chat-working.md', 'app-name.md']) {
    assert.ok(gate.catalog().includes(name));
    assert.ok(!gate.debugJourneys.includes(name));
    assert.notEqual(gate.registry.journeys[name].runner.kind, 'debug');
  }
  assert.ok(gate.catalog().includes('chat-codex.md'));
  assert.ok(gate.catalog().includes('session-summaries.md'));
  for (const name of ['session-reader.md', 'robot-faces.md']) {
    assert.equal(spawnSync(process.execPath, [tool, 'journey', name]).status, 0);
  }
  for (const name of ['../secret.md', 'session-settings.md', 'bot-photo-refresh.md']) {
    const result = spawnSync(process.execPath, [tool, 'journey', name], { encoding: 'utf8' });
    assert.notEqual(result.status, 0);
    assert.match(result.stderr, /FEATURE_NOT_DISPATCHABLE/);
  }
});

test('the real judge command fails a past search change whose product file no journey exercised', () => {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'feature-judge-'));
  try {
    const fixture = JSON.parse(read('tools/fixtures/feature-coverage/pr-380.json'));
    const gh = path.join(directory, 'gh');
    fs.writeFileSync(gh, `#!${process.execPath}\nconst fs = require('node:fs');\nconst path = require('node:path');\nconst args = process.argv.slice(2);\nif (args[0] === 'run') {\n  const dir = args[args.indexOf('-D') + 1];\n  fs.mkdirSync(dir, {recursive:true});\n  fs.writeFileSync(path.join(dir, 'app-source-sha.txt'), process.env.HEAD_SHA);\n  fs.writeFileSync(path.join(dir, 'tooling-proof.txt'), process.env.MISSING_TOOLING ? '' : 'Node tests passed');\n} else if (args.some(arg => arg.includes('/jobs?'))) {\n  console.log(JSON.stringify([{jobs:[{name:'journey session-reader.md / verify',status:'completed',conclusion:'success'}]}]));\n} else if (args.includes('Accept: application/vnd.github.diff')) {\n  process.stdout.write(fs.readFileSync(process.env.FIXTURE_DIFF, 'utf8'));\n} else {\n  console.log(JSON.stringify({number:380,title:'Find inside a chat',body:process.env.PR_BODY ?? 'Author model: openai/gpt-6.1-sol',head:{sha:process.env.HEAD_SHA}}));\n}\n`);
    fs.chmodSync(gh, 0o755);
    const stub = path.join(directory, 'model.cjs');
    fs.writeFileSync(stub, `global.fetch = async () => ({status:200,ok:true,json:async () => ({choices:[{finish_reason:'stop',message:{content:JSON.stringify({verdict:'PASS',summary:'The reader passed.',coverage:[],changed_outcomes:[]})}}]})});`);
    const report = path.join(directory, 'coverage.json');
    const options = {
      cwd: directory,
      encoding: 'utf8',
      env: {
        ...process.env,
        PATH: `${directory}:${process.env.PATH}`,
        NODE_OPTIONS: `--require=${stub}`,
        PICK_RESULT: 'success',
        REPO: 'example/repo',
        PR_NUMBER: '380',
        HEAD_SHA: fixture.headSha,
        MERGE_BASE: 'b'.repeat(40),
        RUN_ID: '1',
        RUN_URL: 'https://github.com/example/repo/actions/runs/1',
        FEATURES: '["session-reader.md"]',
        CHANGED_OUTCOMES: '[]',
        COVERAGE_RECORDED: 'yes',
        UNMAPPED: JSON.stringify(['app/src/main/java/dev/multiprompt/companion/ui/ChatFind.kt']),
        FIXTURE_DIFF: path.join(root, 'tools/fixtures/feature-coverage/pr-380.diff'),
        COVERAGE_REPORT: report,
        VERIFIER_DRY: '1',
      },
    };
    const args = [path.join(root, '.github/scripts/pstack-verifier/verifier.cjs'), 'judge'];
    const result = spawnSync(process.execPath, args, options);
    assert.equal(result.status, 1, result.stderr);
    assert.match(result.stdout, /pstack-verifier: FAIL @/);
    assert.match(result.stdout, /1 changed product file no planned journey exercises: app\/src\/main\/java\/dev\/multiprompt\/companion\/ui\/ChatFind\.kt/);
    assert.match(result.stdout, /FEATURE_NOT_EXERCISED: required journey chat-search\.md was not scheduled/);
    const recorded = JSON.parse(fs.readFileSync(report, 'utf8'));
    assert.equal(recorded.sha, fixture.headSha);
    assert.deepEqual(recorded.accepted, []);
    assert.ok(recorded.plan.outcomes.includes('chat-search.open'));
    assert.match(result.stdout, /Head journey results decide this check/);
    const noRecord = spawnSync(process.execPath, args, { ...options, env: { ...options.env, COVERAGE_RECORDED: '' } });
    assert.equal(noRecord.status, 1, noRecord.stderr);
    assert.match(noRecord.stdout, /No coverage record/);
  } finally { fs.rmSync(directory, { recursive: true, force: true }); }
});

test('pick and judge exchange required IDs and retain the outcome coverage', () => {
  const workflow = read('.github/workflows/pstack-verifier.yml');
  assert.match(workflow, /changed_outcomes: \$\{\{ steps\.pick-retry\.outputs\.changed_outcomes \|\| steps\.pick\.outputs\.changed_outcomes \|\| steps\.pick-request\.outputs\.changed_outcomes \}\}/);
  assert.match(workflow, /CHANGED_OUTCOMES: \$\{\{ needs\.pick\.outputs\.changed_outcomes \}\}/);
  assert.match(workflow, /name: verifier-feature-coverage/);
});

test('the real picker schedules snippets even when the model omits it or fills all three slots', () => {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'snippets-pick-'));
  try {
    const fixture = JSON.parse(read('tools/fixtures/feature-coverage/pr-376.json'));
    const gh = path.join(directory, 'gh');
    mockPickerGithub(gh);
    const stub = path.join(directory, 'model.cjs');
    fs.writeFileSync(stub, `global.fetch = async () => ({status:200,ok:true,json:async () => ({choices:[{finish_reason:'stop',message:{content:JSON.stringify({features:JSON.parse(process.env.MODEL_FEATURES),changed_outcomes:[],change_kind:process.env.CHANGE_KIND,reason:'Model omitted snippets.'})}}]})});`);
    const recipeDiff = path.join(directory, 'recipe.diff');
    fs.writeFileSync(recipeDiff, `diff --git a/${gate.REGISTRY_PATH}/snippets.md b/${gate.REGISTRY_PATH}/snippets.md\n+Save and reuse snippets\n`);
    for (const diff of [path.join(root, 'tools/fixtures/feature-coverage/pr-376.diff'), recipeDiff]) {
      for (const modelFeatures of [[], ['native-skills.md', 'session-reader.md', 'terminal.md']]) {
        const output = path.join(directory, 'outputs');
        fs.writeFileSync(output, '');
        const result = spawnSync(process.execPath, [path.join(root, '.github/scripts/pstack-verifier/verifier.cjs'), 'pick'], {
          cwd: root,
          encoding: 'utf8',
          env: {
            ...process.env,
            PATH: `${directory}:${process.env.PATH}`,
            NODE_OPTIONS: `--require=${stub}`,
              REPO: 'example/repo',
            PR_NUMBER: '376',
            EVENT_HEAD_SHA: fixture.headSha,
            FIXTURE_DIFF: diff,
            MODEL_FEATURES: JSON.stringify(modelFeatures),
            CHANGE_KIND: diff === recipeDiff ? 'tooling' : 'product',
            GITHUB_OUTPUT: output,
          },
        });
        assert.equal(result.status, 0, result.stderr);
        const values = fs.readFileSync(output, 'utf8');
        const features = JSON.parse(values.match(/^features=(.+)$/m)[1]);
        assert.equal(features[0], 'snippets.md', values);
        assert.match(values, /^smoke=no$/m);
        if (diff !== recipeDiff) assert.match(values, /changed_outcomes=.*snippets.save-reuse-delete/);
      }
    }
    assert.equal(gate.baseline['snippets.save-reuse-delete'], undefined);
    assert.equal(gate.registry.outcomes['snippets.save-reuse-delete'].journey, 'snippets.md');
    assert.ok(gate.debugJourneys.includes('snippets.md'));
  } finally { fs.rmSync(directory, { recursive: true, force: true }); }
});

test('snippet citation hints reach the judge and require exact retained head actions, UI and receipts', () => {
  const outcome = 'snippets.save-reuse-delete';
  const journey = 'snippets.md';
  const citations = gate.registry.outcomes[outcome].citations;
  assert.ok(citations, 'Register explicit snippet action, result and side-effect citations');
  assert.ok(gate.catalog().includes(JSON.stringify(citations)), 'The judge must receive the registered citation hints');
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'snippets-citations-'));
  try {
    fs.writeFileSync(path.join(directory, 'app-source-sha.txt'), sha);
    fs.writeFileSync(path.join(directory, 'driver-transcript.txt'), '++ tap_text VERIFY_SNIPPET_2537\n');
    fs.writeFileSync(path.join(directory, 'snippets-state.json'), JSON.stringify({ reused: { composer: ['VERIFY_SNIPPET_2537'] } }, null, 2));
    fs.writeFileSync(path.join(directory, 'snippets-receipts.txt'), 'VERIFY_RECEIVED:VERIFY_SNIPPET_2537\n');
    const args = {
      plan: { product: true, outcomes: [outcome] },
      coverage: [{ outcome, journey, ...citations }],
      directories: { [journey]: directory },
      conclusions: { [journey]: 'success' },
      sha,
    };
    assert.equal(gate.featureErrors(args).accepted.length, 1);
    assert.equal(gate.featureErrors({ ...args, coverage: [] }).errors.length, 1);
    assert.equal(gate.featureErrors({ ...args, sha: 'b'.repeat(40) }).errors.length, 1);
    for (const file of ['driver-transcript.txt', 'snippets-state.json', 'snippets-receipts.txt']) {
      const full = path.join(directory, file);
      const original = fs.readFileSync(full, 'utf8');
      fs.writeFileSync(full, 'Missing snippet proof');
      assert.equal(gate.featureErrors(args).errors.length, 1, file);
      fs.writeFileSync(full, original);
    }
  } finally { fs.rmSync(directory, { recursive: true, force: true }); }
});

test('the real picker schedules AI switch even when the model omits it or fills all three slots', () => {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'ai-switch-pick-'));
  try {
    const fixture = JSON.parse(read('tools/fixtures/feature-coverage/pr-373.json'));
    const gh = path.join(directory, 'gh');
    mockPickerGithub(gh);
    const stub = path.join(directory, 'model.cjs');
    fs.writeFileSync(stub, `global.fetch = async () => ({status:200,ok:true,json:async () => ({choices:[{finish_reason:'stop',message:{content:JSON.stringify({features:JSON.parse(process.env.MODEL_FEATURES),changed_outcomes:[],change_kind:process.env.CHANGE_KIND,reason:'Model omitted AI switch.'})}}]})});`);
    const recipeDiff = path.join(directory, 'recipe.diff');
    fs.writeFileSync(recipeDiff, `diff --git a/${gate.REGISTRY_PATH}/ai-switch.md b/${gate.REGISTRY_PATH}/ai-switch.md\n+Switch Claude to Pi and send a message\n`);
    for (const diff of [path.join(root, 'tools/fixtures/feature-coverage/pr-373.diff'), recipeDiff]) {
      for (const modelFeatures of [[], ['native-skills.md', 'session-reader.md', 'terminal.md']]) {
        const output = path.join(directory, 'outputs');
        fs.writeFileSync(output, '');
        const result = spawnSync(process.execPath, [path.join(root, '.github/scripts/pstack-verifier/verifier.cjs'), 'pick'], {
          cwd: root,
          encoding: 'utf8',
          env: {
            ...process.env,
            PATH: `${directory}:${process.env.PATH}`,
            NODE_OPTIONS: `--require=${stub}`,
              REPO: 'example/repo',
            PR_NUMBER: '373',
            EVENT_HEAD_SHA: fixture.headSha,
            FIXTURE_DIFF: diff,
            MODEL_FEATURES: JSON.stringify(modelFeatures),
            CHANGE_KIND: diff === recipeDiff ? 'tooling' : 'product',
            GITHUB_OUTPUT: output,
          },
        });
        assert.equal(result.status, 0, result.stderr);
        const values = fs.readFileSync(output, 'utf8');
        const features = JSON.parse(values.match(/^features=(.+)$/m)[1]);
        assert.ok(features.includes('ai-switch.md'), values);
        assert.match(values, /^smoke=no$/m);
        if (diff !== recipeDiff) assert.match(values, /changed_outcomes=.*ai.switch/);
      }
    }
    assert.equal(gate.baseline['ai.switch'], undefined);
    assert.equal(gate.registry.outcomes['ai.switch'].journey, 'ai-switch.md');
    assert.ok(gate.debugJourneys.includes('ai-switch.md'));
  } finally { fs.rmSync(directory, { recursive: true, force: true }); }
});

test('the real picker schedules Claude remote control even when the model omits it or fills all three slots', () => {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'remote-control-pick-'));
  try {
    const fixture = { headSha: sha };
    const product = path.join(directory, 'product.diff');
    fs.writeFileSync(product, productDiff('assets/chat_history_reader.py', 'def host_claude_open(): remote_control'));
    const gh = path.join(directory, 'gh');
    mockPickerGithub(gh);
    const stub = path.join(directory, 'model.cjs');
    fs.writeFileSync(stub, `global.fetch = async () => ({status:200,ok:true,json:async () => ({choices:[{finish_reason:'stop',message:{content:JSON.stringify({features:JSON.parse(process.env.MODEL_FEATURES),changed_outcomes:[],change_kind:process.env.CHANGE_KIND,reason:'Model omitted Claude remote control.'})}}]})});`);
    const recipeDiff = path.join(directory, 'recipe.diff');
    fs.writeFileSync(recipeDiff, `diff --git a/${gate.REGISTRY_PATH}/claude-remote-control.md b/${gate.REGISTRY_PATH}/claude-remote-control.md\n+Open Claude remote control\n`);
    for (const diff of [product, recipeDiff]) {
      for (const modelFeatures of [[], ['native-skills.md', 'session-reader.md', 'terminal.md']]) {
        const output = path.join(directory, 'outputs');
        fs.writeFileSync(output, '');
        const result = spawnSync(process.execPath, [path.join(root, '.github/scripts/pstack-verifier/verifier.cjs'), 'pick'], {
          cwd: root,
          encoding: 'utf8',
          env: {
            ...process.env,
            PATH: `${directory}:${process.env.PATH}`,
            NODE_OPTIONS: `--require=${stub}`,
              REPO: 'example/repo',
            PR_NUMBER: '366',
            EVENT_HEAD_SHA: fixture.headSha,
            FIXTURE_DIFF: diff,
            MODEL_FEATURES: JSON.stringify(modelFeatures),
            CHANGE_KIND: diff === recipeDiff ? 'tooling' : 'product',
            GITHUB_OUTPUT: output,
          },
        });
        assert.equal(result.status, 0, result.stderr);
        const values = fs.readFileSync(output, 'utf8');
        const features = JSON.parse(values.match(/^features=(.+)$/m)[1]);
        assert.ok(features.includes('claude-remote-control.md'), values);
        assert.match(values, /^smoke=no$/m);
        if (diff !== recipeDiff) assert.match(values, /changed_outcomes=.*claude.remote-control/);
      }
    }
    assert.equal(gate.baseline['claude.remote-control'], undefined);
    assert.equal(gate.registry.outcomes['claude.remote-control'].journey, 'claude-remote-control.md');
    assert.ok(gate.debugJourneys.includes('claude-remote-control.md'));
  } finally { fs.rmSync(directory, { recursive: true, force: true }); }
});


test('Claude remote-control proof requires its action, connected UI, independent host receipt and exact head', () => {
  const outcome = 'claude.remote-control';
  const journey = 'claude-remote-control.md';
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'remote-control-proof-'));
  const claim = { outcome, journey, ...gate.registry.outcomes[outcome].citations };
  try {
    const priority = gate.registry.journeys[journey].evidence;
    assert.ok(priority['remote-control-connected.json']);
    assert.ok(priority['remote-control-host.json']);
    fs.writeFileSync(path.join(directory, 'app-source-sha.txt'), sha);
    for (const ref of [claim.action, claim.result, claim.sideEffect]) fs.writeFileSync(path.join(directory, ref.file), ref.quote);
    const args = { plan: { product: true, outcomes: [outcome] }, coverage: [claim], directories: { [journey]: directory }, conclusions: { [journey]: 'success' }, sha };
    assert.deepEqual(gate.featureErrors(args).errors, []);
    for (const ref of [claim.action, claim.result, claim.sideEffect]) {
      fs.writeFileSync(path.join(directory, ref.file), 'unrelated proof');
      assert.match(gate.featureErrors(args).errors.join(' '), /FEATURE_NOT_EXERCISED: claude.remote-control/);
      fs.writeFileSync(path.join(directory, ref.file), ref.quote);
    }
    fs.writeFileSync(path.join(directory, 'app-source-sha.txt'), 'b'.repeat(40));
    assert.match(gate.featureErrors(args).errors.join(' '), /exact PR head SHA/);
    for (const name of ['remote_control', 'host_claude_open', 'remoteControl', 'RemoteControl', 'remote-control']) {
      assert.ok(gate.changedOutcomes(productDiff('assets/chat_history_reader.py', name)).includes(outcome), name);
    }
  } finally { fs.rmSync(directory, { recursive: true, force: true }); }
});

test('the real picker schedules AI usage even when the model omits it or fills all three slots', () => {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'ai-usage-pick-'));
  try {
    const fixture = JSON.parse(read('tools/fixtures/feature-coverage/pr-377.json'));
    const gh = path.join(directory, 'gh');
    mockPickerGithub(gh);
    const stub = path.join(directory, 'model.cjs');
    fs.writeFileSync(stub, `global.fetch = async () => ({status:200,ok:true,json:async () => ({choices:[{finish_reason:'stop',message:{content:JSON.stringify({features:JSON.parse(process.env.MODEL_FEATURES),changed_outcomes:[],change_kind:process.env.CHANGE_KIND,reason:'Model omitted AI usage.'})}}]})});`);
    const recipeDiff = path.join(directory, 'recipe.diff');
    fs.writeFileSync(recipeDiff, `diff --git a/${gate.REGISTRY_PATH}/ai-usage.md b/${gate.REGISTRY_PATH}/ai-usage.md\n+Open AI usage and compare host numbers\n`);
    for (const diff of [path.join(root, 'tools/fixtures/feature-coverage/pr-377.diff'), recipeDiff]) {
      for (const modelFeatures of [[], ['native-skills.md', 'session-reader.md', 'terminal.md']]) {
        const output = path.join(directory, 'outputs');
        fs.writeFileSync(output, '');
        const result = spawnSync(process.execPath, [path.join(root, '.github/scripts/pstack-verifier/verifier.cjs'), 'pick'], {
          cwd: root,
          encoding: 'utf8',
          env: {
            ...process.env,
            PATH: `${directory}:${process.env.PATH}`,
            NODE_OPTIONS: `--require=${stub}`,
              REPO: 'example/repo',
            PR_NUMBER: '377',
            EVENT_HEAD_SHA: fixture.headSha,
            FIXTURE_DIFF: diff,
            MODEL_FEATURES: JSON.stringify(modelFeatures),
            CHANGE_KIND: diff === recipeDiff ? 'tooling' : 'product',
            GITHUB_OUTPUT: output,
          },
        });
        assert.equal(result.status, 0, result.stderr);
        const values = fs.readFileSync(output, 'utf8');
        const features = JSON.parse(values.match(/^features=(.+)$/m)[1]);
        assert.ok(features.includes('ai-usage.md'), values);
        assert.match(values, /^smoke=no$/m);
        if (diff !== recipeDiff) assert.match(values, /changed_outcomes=.*ai.usage/);
      }
    }
    assert.equal(gate.baseline['ai.usage'], undefined);
    assert.equal(gate.registry.outcomes['ai.usage'].journey, 'ai-usage.md');
    assert.ok(gate.debugJourneys.includes('ai-usage.md'));
  } finally { fs.rmSync(directory, { recursive: true, force: true }); }
});

test('AI usage proof requires its action, displayed numbers, independent host receipt and exact head', () => {
  const outcome = 'ai.usage';
  const journey = 'ai-usage.md';
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'ai-usage-proof-'));
  const claim = { outcome, journey, ...gate.registry.outcomes[outcome].citations };
  try {
    const priority = gate.registry.journeys[journey].evidence;
    assert.ok(priority['ai-usage-open.json']);
    assert.ok(priority['ai-usage-host.json']);
    fs.writeFileSync(path.join(directory, 'app-source-sha.txt'), sha);
    for (const ref of [claim.action, claim.result, claim.sideEffect]) fs.writeFileSync(path.join(directory, ref.file), ref.quote);
    const args = { plan: { product: true, outcomes: [outcome] }, coverage: [claim], directories: { [journey]: directory }, conclusions: { [journey]: 'success' }, sha };
    assert.deepEqual(gate.featureErrors(args).errors, []);
    for (const ref of [claim.action, claim.result, claim.sideEffect]) {
      fs.writeFileSync(path.join(directory, ref.file), 'unrelated proof');
      assert.match(gate.featureErrors(args).errors.join(' '), /FEATURE_NOT_EXERCISED: ai.usage/);
      fs.writeFileSync(path.join(directory, ref.file), ref.quote);
    }
    fs.writeFileSync(path.join(directory, 'app-source-sha.txt'), 'b'.repeat(40));
    assert.match(gate.featureErrors(args).errors.join(' '), /exact PR head SHA/);
    for (const name of ['AiUsage', 'PlanUsage', 'aiUsage', 'AI usage', 'tokenLadderStatus', 'readTokenLadderStatus', 'token-ladder/status.json']) {
      assert.ok(gate.changedOutcomes(productDiff('ui/AiUsageSheet.kt', name)).includes(outcome), name);
    }
  } finally { fs.rmSync(directory, { recursive: true, force: true }); }
});

test('skill-pill changes and recipe edits schedule their journey even when the picker omits it', () => {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'skill-pills-pick-'));
  try {
    const fixture = JSON.parse(read('tools/fixtures/feature-coverage/pr-378.json'));
    mockPickerGithub(path.join(directory, 'gh'));
    const stub = path.join(directory, 'model.cjs');
    fs.writeFileSync(stub, `global.fetch = async () => ({status:200,ok:true,json:async () => ({choices:[{finish_reason:'stop',message:{content:JSON.stringify({features:JSON.parse(process.env.MODEL_FEATURES),changed_outcomes:[],change_kind:process.env.CHANGE_KIND,reason:'Model omitted skill pills.'})}}]})});`);
    const recipeDiff = path.join(directory, 'recipe.diff');
    fs.writeFileSync(recipeDiff, `diff --git a/${gate.REGISTRY_PATH}/skill-pills.md b/${gate.REGISTRY_PATH}/skill-pills.md\n+Insert and remove a skill pill\n`);
    for (const diff of [path.join(root, 'tools/fixtures/feature-coverage/pr-378.diff'), recipeDiff]) {
      for (const modelFeatures of [[], ['native-skills.md', 'session-reader.md', 'terminal.md']]) {
        const output = path.join(directory, 'outputs');
        fs.writeFileSync(output, '');
        const result = spawnSync(process.execPath, [path.join(root, '.github/scripts/pstack-verifier/verifier.cjs'), 'pick'], {
          cwd: root,
          encoding: 'utf8',
          env: {
            ...process.env,
            PATH: `${directory}:${process.env.PATH}`,
            NODE_OPTIONS: `--require=${stub}`,
              REPO: 'example/repo',
            PR_NUMBER: '378',
            EVENT_HEAD_SHA: fixture.headSha,
            FIXTURE_DIFF: diff,
            MODEL_FEATURES: JSON.stringify(modelFeatures),
            CHANGE_KIND: diff === recipeDiff ? 'tooling' : 'product',
            GITHUB_OUTPUT: output,
          },
        });
        assert.equal(result.status, 0, result.stderr);
        const values = fs.readFileSync(output, 'utf8');
        const features = JSON.parse(values.match(/^features=(.+)$/m)[1]);
        assert.ok(features.includes('skill-pills.md'), values);
        assert.match(values, /^smoke=no$/m);
        if (diff !== recipeDiff) assert.match(values, /changed_outcomes=.*skills.pills/);
      }
    }
    assert.equal(gate.baseline['skills.pills'], undefined);
    assert.equal(gate.registry.outcomes['skills.pills'].journey, 'skill-pills.md');
    for (const [file, text] of [['ui/SkillMessageText.kt', 'paint'], ['ui/DesignKit.kt', 'KitSkillPill'], ['skills/NativeSkills.kt', 'fun insert'], ['ui/MultipromptApp.kt', 'NativeSkills.insert']]) {
      assert.ok(gate.changedOutcomes(productDiff(file, text)).includes('skills.pills'), file);
    }
  } finally { fs.rmSync(directory, { recursive: true, force: true }); }
});

test('skill-pill coverage requires exact head action, painted UI and independent send citations', () => {
  const outcome = 'skills.pills';
  const journey = 'skill-pills.md';
  const citations = gate.registry.outcomes[outcome].citations;
  assert.ok(gate.catalog().includes(JSON.stringify(citations)));
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'skill-pills-citations-'));
  try {
    fs.writeFileSync(path.join(directory, 'app-source-sha.txt'), sha);
    for (const ref of Object.values(citations)) fs.writeFileSync(path.join(directory, ref.file), ref.quote);
    const args = {
      plan: { product: true, outcomes: [outcome] },
      coverage: [{ outcome, journey, ...citations }],
      directories: { [journey]: directory },
      conclusions: { [journey]: 'success' },
      sha,
    };
    assert.equal(gate.featureErrors(args).accepted.length, 1);
    assert.match(gate.featureErrors({ ...args, coverage: [] }).errors.join(' '), /FEATURE_NOT_EXERCISED: skills.pills/);
    for (const ref of Object.values(citations)) {
      fs.writeFileSync(path.join(directory, ref.file), 'Missing skill-pill proof');
      assert.equal(gate.featureErrors(args).errors.length, 1, ref.file);
      fs.writeFileSync(path.join(directory, ref.file), ref.quote);
    }
    assert.match(gate.featureErrors({ ...args, sha: 'b'.repeat(40) }).errors.join(' '), /exact PR head SHA/);
  } finally { fs.rmSync(directory, { recursive: true, force: true }); }
});

test('the real picker schedules chat table even when the model omits it or fills all three slots', () => {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'chat-table-pick-'));
  try {
    const fixture = JSON.parse(read('tools/fixtures/feature-coverage/pr-379.json'));
    const gh = path.join(directory, 'gh');
    mockPickerGithub(gh);
    const stub = path.join(directory, 'model.cjs');
    fs.writeFileSync(stub, `global.fetch = async () => ({status:200,ok:true,json:async () => ({choices:[{finish_reason:'stop',message:{content:JSON.stringify({features:JSON.parse(process.env.MODEL_FEATURES),changed_outcomes:[],change_kind:process.env.CHANGE_KIND,reason:'Model omitted chat table.'})}}]})});`);
    const recipeDiff = path.join(directory, 'recipe.diff');
    fs.writeFileSync(recipeDiff, `diff --git a/${gate.REGISTRY_PATH}/chat-table.md b/${gate.REGISTRY_PATH}/chat-table.md\n+Expand and scroll a chat table\n`);
    const rendererDiff = path.join(directory, 'renderer.diff');
    fs.writeFileSync(rendererDiff, productDiff('java/dev/multiprompt/companion/ui/MarkdownText.kt', 'val widths = listOf(120)'));
    for (const diff of [path.join(root, 'tools/fixtures/feature-coverage/pr-379.diff'), recipeDiff, rendererDiff]) {
      for (const modelFeatures of [[], ['native-skills.md', 'session-reader.md', 'terminal.md']]) {
        const output = path.join(directory, 'outputs');
        fs.writeFileSync(output, '');
        const result = spawnSync(process.execPath, [path.join(root, '.github/scripts/pstack-verifier/verifier.cjs'), 'pick'], {
          cwd: root,
          encoding: 'utf8',
          env: {
            ...process.env,
            PATH: `${directory}:${process.env.PATH}`,
            NODE_OPTIONS: `--require=${stub}`,
              REPO: 'example/repo',
            PR_NUMBER: '379',
            EVENT_HEAD_SHA: fixture.headSha,
            FIXTURE_DIFF: diff,
            MODEL_FEATURES: JSON.stringify(modelFeatures),
            CHANGE_KIND: diff === recipeDiff ? 'tooling' : 'product',
            GITHUB_OUTPUT: output,
          },
        });
        assert.equal(result.status, 0, result.stderr);
        const values = fs.readFileSync(output, 'utf8');
        const features = JSON.parse(values.match(/^features=(.+)$/m)[1]);
        assert.ok(features.includes('chat-table.md'), values);
        assert.match(values, /^smoke=no$/m);
        if (diff !== recipeDiff) assert.match(values, /changed_outcomes=.*chat-table.expand/);
      }
    }
    assert.equal(gate.baseline['chat-table.expand'], undefined);
    assert.equal(gate.registry.outcomes['chat-table.expand'].journey, 'chat-table.md');
    assert.ok(gate.debugJourneys.includes('chat-table.md'));
  } finally { fs.rmSync(directory, { recursive: true, force: true }); }
});


test('table proof needs its expand action, far-cell result and exact head', () => {
  const outcome = 'chat-table.expand';
  const journey = 'chat-table.md';
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'chat-table-proof-'));
  const claim = { outcome, journey, ...gate.registry.outcomes[outcome].citations };
  try {
    fs.writeFileSync(path.join(directory, 'app-source-sha.txt'), sha);
    for (const ref of [claim.action, claim.result]) fs.writeFileSync(path.join(directory, ref.file), ref.quote);
    const args = { plan: { product: true, outcomes: [outcome] }, coverage: [claim], directories: { [journey]: directory }, conclusions: { [journey]: 'success' }, sha };
    assert.deepEqual(gate.featureErrors(args).errors, []);
    for (const ref of [claim.action, claim.result]) {
      fs.writeFileSync(path.join(directory, ref.file), 'unrelated proof');
      assert.match(gate.featureErrors(args).errors.join(' '), /FEATURE_NOT_EXERCISED: chat-table.expand/);
      fs.writeFileSync(path.join(directory, ref.file), ref.quote);
    }
    fs.writeFileSync(path.join(directory, 'app-source-sha.txt'), 'b'.repeat(40));
    assert.match(gate.featureErrors(args).errors.join(' '), /exact PR head SHA/);
    assert.ok(gate.changedOutcomes(productDiff('java/dev/multiprompt/companion/ui/MarkdownText.kt', 'val widths = listOf(120)')).includes(outcome));
    for (const name of ['ExpandedChatTable', 'ChatTable', 'MarkdownTable', 'table-expand', 'table-sheet', 'table-close']) {
      assert.ok(gate.changedOutcomes(productDiff('ui/MarkdownText.kt', name)).includes(outcome), name);
    }
  } finally { fs.rmSync(directory, { recursive: true, force: true }); }
});

test('the real picker schedules clear-ranking code and recipe edits even when the model omits it', () => {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'clear-ranking-pick-'));
  try {
    const fixture = JSON.parse(read('tools/fixtures/feature-coverage/pr-381.json'));
    const gh = path.join(directory, 'gh');
    mockPickerGithub(gh);
    const stub = path.join(directory, 'model.cjs');
    fs.writeFileSync(stub, `global.fetch = async () => ({status:200,ok:true,json:async () => ({choices:[{finish_reason:'stop',message:{content:JSON.stringify({features:JSON.parse(process.env.MODEL_FEATURES),changed_outcomes:[],change_kind:process.env.CHANGE_KIND,reason:'Model omitted clear ranking.'})}}]})});`);
    const recipeDiff = path.join(directory, 'recipe.diff');
    fs.writeFileSync(recipeDiff, `diff --git a/${gate.REGISTRY_PATH}/clear-ranking.md b/${gate.REGISTRY_PATH}/clear-ranking.md\n+Find and send Claude clear\n`);
    const rankingDiff = path.join(directory, 'ranking.diff');
    fs.writeFileSync(rankingDiff, productDiff('skills/NativeSkills.kt', 'val rank = score(skill.name, skill.description, query)'));
    const historicalPlan = gate.planChange(read('tools/fixtures/feature-coverage/pr-381.diff'), []);
    const historicalPick = verifier.includeRequiredJourneys({ features: ['clear-ranking.md'], dropped: [], smoke: true }, historicalPlan);
    assert.deepEqual(historicalPick.features, ['native-skills.md', 'claude-remote-control.md', 'skill-pills.md', 'clear-ranking.md', 'multibot-reader.md']);
    for (const diff of [rankingDiff, recipeDiff]) {
      for (const features of [[], ['native-skills.md', 'session-reader.md', 'terminal.md']]) {
        const output = path.join(directory, 'outputs');
        fs.writeFileSync(output, '');
        const result = spawnSync(process.execPath, [path.join(root, '.github/scripts/pstack-verifier/verifier.cjs'), 'pick'], {
          cwd: root, encoding: 'utf8',
          env: {
            ...process.env, PATH: `${directory}:${process.env.PATH}`, NODE_OPTIONS: `--require=${stub}`,
            REPO: 'example/repo', PR_NUMBER: '381', EVENT_HEAD_SHA: fixture.headSha,
            FIXTURE_DIFF: diff, MODEL_FEATURES: JSON.stringify(features), CHANGE_KIND: diff === recipeDiff ? 'tooling' : 'product',
            GITHUB_OUTPUT: output,
          },
        });
        assert.equal(result.status, 0, result.stderr);
        const values = fs.readFileSync(output, 'utf8');
        const selected = JSON.parse(values.match(/^features=(.+)$/m)[1]);
        assert.ok(selected.includes('clear-ranking.md'), values);
        assert.match(values, /^smoke=no$/m);
        if (diff !== recipeDiff) assert.match(values, /changed_outcomes=.*claude.clear-ranking/);
      }
    }
    assert.equal(gate.baseline['claude.clear-ranking'], undefined);
    assert.equal(gate.registry.outcomes['claude.clear-ranking'].journey, 'clear-ranking.md');
    assert.ok(gate.debugJourneys.includes('clear-ranking.md'));
    for (const [file, text] of [['skills/NativeSkills.kt', 'score(name, description, query)'],
      ['ui/MultipromptApp.kt', 'NativeSkills.menu(reader.nativeSkills, skillQuery)'],
      ['ui/MultipromptApp.kt', 'NativeSkillPicker']]) {
      const plan = gate.planChange(productDiff(file, text), []);
      assert.ok(plan.outcomes.includes('claude.clear-ranking'));
      assert.ok(verifier.includeRequiredJourneys({ features: [], dropped: [], smoke: true }, plan).features.includes('clear-ranking.md'));
    }
  } finally { fs.rmSync(directory, { recursive: true, force: true }); }
});

test('clear ranking citations require retained head ranking, action and exact independent receipt', () => {
  const outcome = 'claude.clear-ranking';
  const journey = 'clear-ranking.md';
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'clear-ranking-proof-'));
  const claim = { outcome, journey, ...gate.registry.outcomes[outcome].citations };
  try {
    const priority = gate.registry.journeys[journey].evidence;
    assert.ok(priority['clear-query.json']);
    assert.ok(priority['clear-receipts.txt']);
    assert.ok(gate.catalog().includes(JSON.stringify(gate.registry.outcomes[outcome].citations)));
    fs.writeFileSync(path.join(directory, 'app-source-sha.txt'), sha);
    for (const ref of [claim.action, claim.result, claim.sideEffect]) fs.writeFileSync(path.join(directory, ref.file), ref.quote);
    const args = { plan: { product: true, outcomes: [outcome] }, coverage: [claim], directories: { [journey]: directory }, conclusions: { [journey]: 'success' }, sha };
    assert.deepEqual(gate.featureErrors(args).errors, []);
    for (const ref of [claim.action, claim.result, claim.sideEffect]) {
      fs.writeFileSync(path.join(directory, ref.file), 'unrelated proof');
      assert.match(gate.featureErrors(args).errors.join(' '), /FEATURE_NOT_EXERCISED: claude.clear-ranking/);
      fs.writeFileSync(path.join(directory, ref.file), ref.quote);
    }
    assert.equal(gate.featureErrors({ ...args, coverage: [] }).errors.length, 1);
    assert.equal(gate.featureErrors({ ...args, sha: 'b'.repeat(40) }).errors.length, 1);
    assert.equal(gate.featureErrors({ ...args, conclusions: { 'native-skills.md': 'success' } }).errors.length, 1);
  } finally { fs.rmSync(directory, { recursive: true, force: true }); }
});

test('Removed appearance picker and reader menu changes schedule their registered verify.yml journeys on PRs', () => {
  for (const [file, text, journey] of [
    ['java/dev/multiprompt/companion/ui/BotLookSheet.kt', 'BotLookSheet(', 'bot-look.md'],
    ['java/dev/multiprompt/companion/ui/MultipromptApp.kt', 'label = "Bot look"', 'bot-look.md'],
    ['java/dev/multiprompt/companion/ui/MultipromptApp.kt', 'renameDraft = it', 'reader-controls.md'],
    ['java/dev/multiprompt/companion/ui/MultipromptApp.kt', 'onTechnicalModeChanged(!technicalMode)', 'reader-controls.md'],
    ['java/dev/multiprompt/companion/ui/MultipromptApp.kt', 'label = "Sunlight mode on"', 'reader-controls.md'],
    ['java/dev/multiprompt/companion/ui/MultipromptApp.kt', 'ReaderMenuPage.MORE', 'reader-controls.md'],
    ['java/dev/multiprompt/companion/ui/MultipromptApp.kt', 'pinPageOpen = true', 'reader-controls.md'],
    ['java/dev/multiprompt/companion/ui/MultipromptApp.kt', 'computerTargetOpen = false', 'reader-controls.md'],
    ['java/dev/multiprompt/companion/ui/MultipromptApp.kt', 'label = "Add file"', 'reader-controls.md'],
    ['java/dev/multiprompt/companion/ui/ComputerView.kt', 'onBack()', 'reader-controls.md'],
    ['java/dev/multiprompt/companion/ui/DeepgramKeySheet.kt', 'onSaved()', 'reader-controls.md'],
    ['java/dev/multiprompt/companion/ui/ReaderInformationSheets.kt', 'onDismiss()', 'reader-controls.md'],
  ]) {
    const diff = productDiff(file, text);
    const plan = gate.planChange(diff, []);
    const selected = verifier.includeRequiredJourneys({ features: [], dropped: [], smoke: true }, plan, diff);
    assert.ok(selected.features.includes(journey), text);
    assert.equal(gate.registry.journeys[journey].runner.workflow, 'verify.yml');
  }
  const diff = ['bot-look.md', 'reader-controls.md'].map(name => {
    const recipe = `${gate.REGISTRY_PATH}/${name}`;
    return `diff --git a/${recipe} b/${recipe}\n--- a/${recipe}\n+++ b/${recipe}\n@@ -1 +1 @@\n-old\n+Extended menu journey\n`;
  }).join('');
  const selected = verifier.includeRequiredJourneys({ features: [], dropped: [], smoke: true }, { outcomes: [] }, diff);
  assert.deepEqual(selected.features.sort(), ['bot-look.md', 'reader-controls.md']);
});


test('Pi login changes always pick the registered head journey through its existing driver', () => {
  const file = 'java/dev/multiprompt/companion/reader/PiLoginPrompt.kt';
  const diff = productDiff(file, 'message.hostItem');
  const plan = gate.planChange(diff, []);
  assert.ok(plan.outcomes.includes('chat.pi-login'));
  for (const features of [[], ['ai-switch.md', 'reader-version.md', 'settings-controls.md']]) {
    const picked = verifier.includeRequiredJourneys({ features, dropped: [], smoke: true }, plan, diff);
    assert.ok(picked.features.includes('pi-login.md'));
    assert.equal(picked.smoke, false);
  }
  assert.equal(gate.registry.outcomes['chat.pi-login'].journey, 'pi-login.md');
  assert.equal(verifier.journeyRunners(['pi-login.md'])['pi-login.md'].feature, 'ai-switch.md');
  assert.ok(gate.registry.journeys['pi-login.md'].evidence['pi-login-browser.json']);
});

test('avatar removal keeps palette and serialization while scheduling the affected surfaces', () => {
  const ui = 'app/src/main/java/dev/multiprompt/companion/ui/';
  for (const file of ['MultipromptApp.kt', 'RoomUi.kt', 'BotAvatar.kt']) {
    const source = read(ui + file);
    assert.doesNotMatch(source, /\bBotAvatar\s*\(|\bBotLookSheet\s*\(|label = "Bot look"/);
  }
  assert.match(read(ui + 'BotAvatar.kt'), /internal const val BOT_COLORS = 8/);
  assert.match(read(ui + 'BotAvatar.kt'), /internal fun botPaletteColor/);
  for (const [file, text, journey] of [
    ['MultipromptApp.kt', 'SessionCard(', 'robot-faces.md'],
    ['MultipromptApp.kt', 'ReaderTopBar(', 'robot-faces.md'],
    ['MultipromptApp.kt', 'ChatMentionPicker(', 'message-reply.md'],
    ['RoomUi.kt', 'RoomRow(', 'room-order.md'],
  ]) {
    const diff = productDiff('java/dev/multiprompt/companion/ui/' + file, text);
    const selected = verifier.includeRequiredJourneys({ features: [], dropped: [], smoke: true }, gate.planChange(diff, []), diff);
    assert.ok(selected.features.includes(journey), file + ': ' + text);
  }
});

test('changed product outcomes survive the journey cap ahead of helper-only edits', () => {
  const script = name => path.posix.join(gate.REGISTRY_PATH, '../scripts', name);
  const paths = [
    `${gate.REGISTRY_PATH}/robot-faces.md`,
    `${gate.REGISTRY_PATH}/session-drafts.md`,
    `${gate.REGISTRY_PATH}/sessions.md`,
    script('inbox-poll-drive.sh'),
    script('control-journeys-drive.sh'),
    script('message-reply-drive.sh'),
    script('inbox-controls-drive.sh'),
    script('session-fresh-start-drive.sh'),
    script('room-order-drive.sh'),
  ];
  const diff = paths.map(file => `diff --git a/${file} b/${file}\n--- a/${file}\n+++ b/${file}\n@@ -1 +1 @@\n-old\n+new\n`).join('')
    + productDiff('java/dev/multiprompt/companion/ui/RoomUi.kt', 'RoomRow(room)');
  const plan = gate.planChange(diff, []);
  const selected = verifier.includeRequiredJourneys({ features: [], dropped: [] }, plan, diff);
  assert.equal(selected.features.length, gate.MAX_PR_JOURNEYS);
  for (const id of plan.outcomes) {
    const journey = gate.registry.outcomes[id].journey;
    if (gate.prJourneys.includes(journey)) assert.ok(selected.features.includes(journey), id);
  }
  assert.ok(selected.features.includes('room-order.md'));
});
