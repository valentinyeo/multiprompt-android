const test = require('node:test');
const assert = require('node:assert/strict');
const { readFileSync } = require('node:fs');
const { spawnSync } = require('node:child_process');
const path = require('node:path');

const workflow = readFileSync(path.join(__dirname, '../.github/workflows/release.yml'), 'utf8');
const job = name => {
  const found = workflow.split(`  ${name}:\n`)[1]?.split(/^  [\w-]+:\n/m)[0];
  assert.ok(found, `Missing release job: ${name}`);
  return found;
};
const standard = job('build-and-publish');
const m3 = job('build-and-publish-m3');
const step = (source, name) => {
  const found = source.split(/(?=^      - )/m).find(value => value.startsWith(`      - name: ${name}\n`));
  assert.ok(found, `Missing release step: ${name}`);
  return found;
};

const channels = [
  [standard, 'release', 'assembleRelease', 'multiprompt-companion', 'android-latest'],
  [m3, 'M3', 'assembleM3', 'multiprompt-m3', 'android-m3-latest'],
];

test('signed release and M3 APKs build on independent hosted runners', () => {
  assert.deepEqual([...workflow.split('\njobs:\n')[1].matchAll(/^  ([\w-]+):$/gm)].map(match => match[1]), ['build-and-publish', 'build-and-publish-m3']);
  assert.doesNotMatch(workflow, /^\s+needs:|^\s+continue-on-error:/m);
  for (const [source, label, task] of channels) {
    assert.match(source, /^    runs-on: ubuntu-24\.04$/m);
    const build = step(source, `Build signed ${label} APK`);
    assert.match(build, new RegExp(`tools/ci/gradle-retry\\.sh --no-daemon ${task}\\n`));
    assert.deepEqual(build.match(/assemble\w+/g), [task]);
    assert.doesNotMatch(build, /release_pid=|&\s*\n\s*m3_pid=/);
  }
  assert.ok(m3.indexOf(step(m3, 'Build signed M3 APK')) < m3.indexOf(step(m3, 'Launch signed M3 APK')));
});

test('only M3 publishing waits for its successful signed launch check', () => {
  const launch = step(m3, 'Launch signed M3 APK');
  assert.match(launch, /id: release-launch\n/);
  assert.match(launch, /bash tools\/release-launch\.sh/);
  assert.doesNotMatch(launch, /continue-on-error:|if:/);
  assert.doesNotMatch(workflow, /release-proof\.sh|Prepare signed release journey|Record signed release journey|Upload release proof/);
  const publish = step(m3, 'Publish fixed android-m3-latest channel');
  assert.match(publish, /if: success\(\) && steps\.release-launch\.outcome == 'success'/);
  assert.ok(m3.indexOf(launch) < m3.indexOf(publish));
  assert.doesNotMatch(standard, /release-launch|android-emulator-runner|android-m3-latest|assembleM3/);
  assert.doesNotMatch(step(standard, 'Publish fixed android-latest channel'), /if:|continue-on-error:/);
  const evidence = step(m3, 'Upload launch evidence');
  assert.match(evidence, /if: always\(\)/);
  assert.match(evidence, /name: release-launch-evidence\n/);
  assert.match(evidence, /path: build\/release-launch-evidence\//);
});

test('both channels retain full history scanning, version resolution and release signing', () => {
  assert.match(workflow, /^permissions:\n  contents: write$/m);
  assert.match(workflow, /^concurrency:\n  group: android-release\n  cancel-in-progress: false$/m);
  for (const [source] of channels) {
    assert.match(source, /fetch-depth: 0/);
    const scan = step(source, 'Scan release history for secrets');
    assert.match(scan, /gitleaks\/releases\/download\/v8\.24\.3/);
    assert.match(scan, /gitleaks" detect --no-banner --source \. --redact --log-opts "\$GITHUB_SHA"/);
    assert.ok(source.indexOf(scan) < source.indexOf(step(source, 'Restore release signing key')));
    const version = step(source, 'Resolve version');
    assert.match(version, /REQUESTED: \$\{\{ inputs\.version_name \}\}/);
    assert.match(version, /version_name="0\.1\.\$\{GITHUB_RUN_NUMBER\}"/);
    assert.match(version, /VERSION_CODE=\$\(\(100000 \+ GITHUB_RUN_NUMBER\)\)/);
    assert.match(version, /Invalid version name:/);
    const signing = step(source, 'Restore release signing key');
    for (const secret of ['ANDROID_KEYSTORE_BASE64', 'ANDROID_KEYSTORE_PASSWORD', 'ANDROID_KEY_ALIAS', 'ANDROID_KEY_PASSWORD']) {
      assert.ok(signing.includes(`secrets.${secret}`));
    }
    assert.match(signing, /Missing required GitHub secret:/);
    assert.match(signing, /base64 --decode > signing\/multiprompt-companion\.jks/);
    assert.match(signing, /cat > keystore\.properties/);
  }
  for (const name of ['Scan release history for secrets', 'Resolve version', 'Restore release signing key']) {
    assert.equal(step(standard, name), step(m3, name));
  }
});

test('each channel checks its own baseline profile, mapping and downgrade guard before publishing', () => {
  for (const [source, label, , name, channel] of channels) {
    const variant = label.toLowerCase();
    const baseline = step(source, `Check the baseline profile is compiled into the ${label} APK`);
    assert.ok(baseline.includes(`run: node tools/baseline-profile.mjs apk app/build/outputs/apk/${variant}/app-${variant}.apk\n`));
    const mapping = step(source, `Retain the ${label} R8 mapping for retrace`);
    assert.ok(mapping.includes(`mapping=app/build/outputs/mapping/${variant}/mapping.txt`));
    assert.match(mapping, /test -s "\$mapping"/);
    assert.ok(mapping.includes(`cp "$mapping" "build/r8-mapping/${name}-mapping.txt"`));
    assert.ok(mapping.includes(`cp "$mapping" "build/r8-mapping/${name}-$VERSION_NAME-mapping.txt"`));
    const reject = step(source, 'Reject older releases');
    assert.ok(reject.includes(`channel=${channel}\n`));
    assert.ok(reject.includes(`manifest=${name}-update.json\n`));
    assert.match(reject, /jq -er '\.versionCode \| select\(type == "number" and \. >= 0 and floor == \.\)'/);
    assert.match(reject, /--json body/);
    assert.equal((reject.match(/test "\$VERSION_CODE" -gt "\$previous_code"/g) ?? []).length, 2);
    const publish = step(source, `Publish fixed ${channel} channel`);
    for (const check of [baseline, mapping, reject]) {
      assert.ok(source.indexOf(check) < source.indexOf(publish));
    }
    assert.ok(publish.includes(`build/r8-mapping/${name}-mapping.txt`));
  }
});

test('parallel jobs upload separate APK and retained mapping artifacts', () => {
  const names = [];
  for (const [source, label, , name] of channels) {
    const uploads = source.split(/(?=^      - )/m).filter(value => /uses: actions\/upload-artifact@v4/.test(value));
    names.push(...uploads.map(value => value.match(/^          name: (.+)$/m)?.[1]));
    const mapping = step(source, 'Upload the R8 mapping as a release artifact');
    assert.ok(mapping.includes(`name: r8-mapping-${source === m3 ? 'm3-' : ''}` + '${{ env.VERSION_NAME }}\n'));
    assert.match(mapping, /path: build\/r8-mapping\//);
    assert.match(mapping, /retention-days: 90/);
    assert.match(mapping, /if-no-files-found: error/);
    const apk = uploads.find(value => value.includes(`name: ${name}-`));
    assert.ok(apk, `Missing APK artifact for ${name}`);
    const directory = source === m3 ? 'android-m3' : 'android-release';
    assert.ok(apk.includes(`build/${directory}/*`));
    assert.doesNotMatch(apk, /app\/build\//);
    assert.ok(source.includes(`cp "$source_apk" "$release_dir/app-${label.toLowerCase()}.apk"`));
    assert.match(apk, /if-no-files-found: error/);
  }
  assert.equal(names.length, 5);
  assert.ok(names.every(Boolean));
  assert.equal(new Set(names).size, names.length);
});

test('the update manifest copies the built release APK without a recording digest gate', () => {
  const manifest = step(standard, 'Build verified update manifest and carry forward its changelog history');
  assert.match(manifest, /cp "\$source_apk" "\$release_dir\/multiprompt-companion.apk"/);
  assert.match(manifest, /sha256=\$\(sha256sum "\$release_dir\/multiprompt-companion.apk"/);
  assert.doesNotMatch(manifest, /recorded-apk-sha256/);
});

test('M3 baseline proof prefers the split artifact and still accepts historical combined releases', () => {
  const prepare = readFileSync(path.join(__dirname, 'app-name/prepare.sh'), 'utf8');
  const selector = prepare.match(/python3 - "\$candidate\/artifacts\.json" <<'PY'\n([\s\S]*?)\nPY/)[1]
    .replace('open(sys.argv[1], encoding="utf-8")', 'sys.stdin');
  const legacy = { name: 'multiprompt-companion-0.1.123', id: 1, expired: false };
  const split = { name: 'multiprompt-m3-0.1.123', id: 2, expired: false };
  for (const [artifacts, expected] of [
    [[legacy], legacy.name],
    [[legacy, split], split.name],
    [[split, legacy], split.name],
    [[split], split.name],
    [[legacy, { ...split, expired: true }], null],
    [[split, { ...split, id: 3 }], null],
    [[], null],
  ]) {
    const result = spawnSync('python3', ['-B', '-c', selector], {
      input: JSON.stringify({ total_count: artifacts.length, artifacts }),
      encoding: 'utf8',
    });
    assert.equal(result.status, expected ? 0 : 1, result.stderr);
    if (expected) assert.equal(result.stdout.trim(), expected);
  }
});
