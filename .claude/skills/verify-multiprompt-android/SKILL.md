---
name: verify-multiprompt-android
description: Verify a multiprompt Android change on GitHub's hosted emulator by driving the real APK with scripts/mpa, then reconcile the retained evidence before claiming the feature works.
---

# Verify multiprompt Android

Read [the feature index](features/README.md) first. Everything that builds or runs the app happens on GitHub, never on the local server: no local Gradle, no local emulator, no imitation of the workflow.

## Surface and harness

The app is a Jetpack Compose Android client. Three harnesses prove different things, and a change usually needs one of them plus a source pass:

- [scripts/mpa](scripts/mpa) drives the real APK on GitHub's hosted emulator through [.github/workflows/verify.yml](.github/workflows/verify.yml). Python 3, standard library only, one JSON object per command, `--help` on every subcommand and `--dry-run` on anything that changes state.
- `node tools/verify-published.mjs android-latest` checks the live release manifest of the published APK: version name, positive version code, full commit SHA, byte size and SHA-256, and that the APK URL ends with the channel file.
- `python3 tools/mpa-cli.test.py` and [tools/check.sh](tools/check.sh) `source` verify the CLI and the source tree offline, with no device and no build.

`--xml PATH` replays a captured UI dump instead of dumping the phone, which is how the CLI tests run without a device. A failure prints `{"ok": false, "error": "...", "message": "...", "next": "..."}` and exits 1, and `next` names the command to run instead.

## Launch

Dispatch one journey on a fresh hosted emulator. Every run gets its own runner, emulator, keypair and fixture, so never drive another run's device.

```bash
.claude/skills/verify-multiprompt-android/scripts/mpa launch --force-stop --wait-text Inbox
gh workflow run verify.yml -R valentinyeo/multiprompt-android --ref <branch> -f feature=<feature>.md
```

Poll GitHub at most once a minute. If dispatch says the workflow must exist on the default branch, report that error and stop; do not push around it.

## Doctor

Read-only proof that the device is worth driving. It never launches, grants or seeds, and it fails when a browser or another app sits in front of the app.

```bash
EXPECTED_VERSION="$EXPECTED_VERSION" EVIDENCE="$PWD/verification-evidence" .claude/skills/verify-multiprompt-android/scripts/mpa doctor
```

It requires boot completion, the expected `versionName`, a resumed `MainActivity` and a non-empty UI dump containing the app package, and writes `package.txt`, `activity.txt` and `doctor.xml`. Rerun it first whenever the screen looks wrong.

## Drive

```bash
.claude/skills/verify-multiprompt-android/scripts/mpa seed --session verify-session
.claude/skills/verify-multiprompt-android/scripts/mpa tap text verify-session
.claude/skills/verify-multiprompt-android/scripts/mpa read --wait-text 'Message verify-session'
.claude/skills/verify-multiprompt-android/scripts/mpa fill 'Message verify-session' /cl
.claude/skills/verify-multiprompt-android/scripts/mpa hold text REPLY_BUBBLE_418
.claude/skills/verify-multiprompt-android/scripts/mpa key back
.claude/skills/verify-multiprompt-android/scripts/mpa swipe --axis vertical --direction forward
```

`tap` resolves an enabled label through the shared journey planner, scrolls it into view and rejects a tap center covered by another control, so never use raw coordinates. `read --select` answers one selector, with `--inside LABEL` scoping it to one row, and `--wait-absent` proves a state is gone. `fill` clears the field, types the value, reads it back and dismisses the keyboard; a literal `%s` becomes a space.

## Evidence

```bash
.claude/skills/verify-multiprompt-android/scripts/mpa screenshot reader-menu
.claude/skills/verify-multiprompt-android/scripts/mpa proof --name reader-sync --require-text 'Sign in to sync' --forbid-text 'Sync: signed in' --note SIGNED_OUT_SYNC_MENU_OK
gh run download <id> -R valentinyeo/multiprompt-android
```

`screenshot` keeps a numbered PNG/XML pair in `$EVIDENCE`. `proof` asserts required and forbidden text and descriptions, writes `NAME.json` and a proof file, and exits non-zero on a failed assertion; `--order A --order B` requires each row exactly once, fully on screen, in that order.

The proof standard is a real user path, the action plus the resulting screen, and an independent side effect such as a host receipt. A final screenshot alone is not proof, and a green job you never inspected is not verified. LOOK at the downloaded PNGs, read the XML and the receipts, and reconcile them with the transcript. Report the entry points that were not exercised instead of treating the feature map as coverage.

## Cleanup

```bash
.claude/skills/verify-multiprompt-android/scripts/mpa cleanup --fixture "$FIXTURE"
```

It copies fixture logs into the evidence, stops only the tmux and sshd PIDs that fixture setup recorded, and removes the generated keys. It never kills by process name and never deletes evidence. The hosted runner is disposed with the job, so never cancel a run as a substitute for normal cleanup.

## Feature map

[features/README.md](features/README.md) is the generated index of every registered journey, its outcomes, its workflow and its priority evidence. [features/registry.json](features/registry.json) is the source of truth; run `node .github/scripts/pstack-verifier/coverage.cjs generate` after editing it, and CI rejects drift.

Three deeper guides cover the areas this skill is used for most:

- [Inbox splits and buckets](features/guides/inbox-splits.md)
- [Chat reader](features/guides/chat-reader.md)
- [Account sync](features/guides/account-sync.md)
