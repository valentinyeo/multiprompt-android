---
name: formal-verify-sync
description: Exhaustively model-check the Multibot sync CRDT merge, the inbox bucket partition and the Android update verifier before changing account sync, session buckets or in-app updates.
---

# Formal verify sync

[scripts/check_invariants.py](scripts/check_invariants.py) is a bounded exhaustive model checker in Python 3, standard library only. It copies the branch logic of three real Kotlin files into a small model, enumerates every state in a declared bound, and fails on the first counterexample. The unmodified model runs in about 0.3 seconds; `--self-test` runs in about 1.6 seconds.

The tool is a model checker, not a proof assistant. Bounds are small enough to enumerate completely and large enough to catch the tie-break and boundary mistakes this code has made before.

## What is verified

1. **`MultibotSyncMerge` CRDT/LWW algebra** over `app/src/main/java/dev/multiprompt/companion/account/MultibotSyncMerge.kt`.
   Every entity triple over clocks `{0, 1, 2}`, deleted `{false, true}` and values `{null, false, true, {"k":"a"}, {"k":"b"}}`, that is 30 entities and 27,930 states. Checks idempotence `merge(a, a) == a`, commutativity, associativity, and the byte tie-break that makes the winner order-independent.
2. **Delete-wins on an equal effective clock** in the same file. A tombstone and a live value at the same `effectiveClock` must resolve to the tombstone in both argument orders. This is what stops a resurrected deleted host or workspace on a second device.
3. **Workspace placement** over `mergePlacement` in the same file. Live session entities over clocks `{0, 1, 2}`, move stamps `{none, 0, 1, 2}` and three workspaces, that is 36 entities and 47,988 states. A missing stamp counts as the entity clock, as on Desktop. The newest move must win whatever the entity clocks say, so stamped chat activity can never undo a workspace move. Same three laws.
4. **Favicon hash semilattice** over `mergeHashes` in the same file. Same three laws over maps of `{k0, k1}` to hash strings drawn from `{"", "a", "b", "ab"}`, 9,723 states. The merge must never drop a hash that only the remote side holds.
5. **`SessionBucketFilter` partition** over `app/src/main/java/dev/multiprompt/companion/data/SessionBucketFilter.kt`. All 32 combinations of `(multibotArchived, multibotArchiveKillProcess, inHibernatedKeys, inArchivedKeys, inDissolvedKeys)`, plus the lifecycle record's own `dissolved` and hibernation flags. Every session must land in exactly one of OPEN, WAITING, ARCHIVE or DISSOLVED through `inBucket`, and `bucketOf` must agree with `inBucket`.
6. **`UpdateApkVerification` acceptance** over `app/src/main/java/dev/multiprompt/companion/update/UpdateApkVerification.kt`. All 32 combinations of `(hasExpectedSha256, sha256Matches, hasExpectedCert, certMatches, versionMonotonic)`. The model calls the same two entry points with the same short-circuit order as `app/src/main/java/dev/multiprompt/companion/update/UpdateManager.kt`, and asserts that a build with any failed security check is never accepted while a fully valid build still is.

The model mirrors commit `f5069a9f30f717a3987acb35ef66c4e7078941b5` plus the workspace placement rule from `MBRU-578`.

## Bounds and assumptions

- Entity clocks stop at 2. Three distinct clocks are enough to exercise every branch of a three-way comparison; larger values add no new path.
- `extra` on a `SyncEntity` is fixed empty, and the snapshot's `extra` map and the id lists are not modelled. The merge of those fields is a plain left-biased union and carries no ordering law.
- `winnerBytes` compares the exact JSON text the app builds. The model rebuilds that text with the same keys and the same null handling, but it does not run the Android `JSONObject` writer, so a change to the wire field names has to be copied here by hand.
- The placement check leaves out groups and the `general` repair, which `MultibotSyncMergeTest` covers.
- Hash values come from a four-element alphabet. That is enough for the max-semilattice to be non-trivial, not enough to say anything about real favicon payloads.
- The update model takes package, manifest version and signer equality as booleans. It does not model APK parsing, `PackageManager`, or the installer session.

## Not covered

- Networking, authentication, OTP, retry policy and partial snapshots in `app/src/main/java/dev/multiprompt/companion/account/MultibotSyncEngine.kt`.
- `UnreadOnlyFilter`, `InboxSplitFilter`, sorting, pinning and reminders, which sit next to the bucket filter but are separate decisions.
- Anything on a real phone: a green model says nothing about rendering, signing or the installer. Live proof still comes from the verify skill.
- Kotlin's own type safety. The model is deliberately untyped, so a Kotlin change that keeps the same logic keeps the same result.

## Commands

```bash
python3 .claude/skills/formal-verify-sync/scripts/check_invariants.py
python3 .claude/skills/formal-verify-sync/scripts/check_invariants.py --self-test
```

The first command prints the state count and every invariant group. The second flips one behaviour per invariant (live-wins on an equal clock, a local-biased tie-break, activity reverting a workspace move, dropped remote-only hashes, archived sessions leaking into OPEN, a bypassed SHA-256 check), asserts that the matching invariant fails, then re-runs the clean model and requires it to pass.

## Reading a failure

A failure prints the invariant, the exact inputs, what the model returned and what the invariant requires.

1. Open the Kotlin file the invariant names and read the corresponding branch.
2. If the code differs from the model, the model has drifted: fix [scripts/check_invariants.py](scripts/check_invariants.py) and keep the invariant.
3. If the code matches the model, the failure is a real bug. Write the failing triple into a Kotlin test first, then fix the code.

Do not widen the bounds or delete an invariant to get a green run. A silently weakened model is worse than no model.

## Advancing the sync commit

After `/maintain-formal-verification-skill` reviews a change to any of the three covered files, list the three files and the reached commit:

- `app/src/main/java/dev/multiprompt/companion/account/MultibotSyncMerge.kt`
- `app/src/main/java/dev/multiprompt/companion/data/SessionBucketFilter.kt`
- `app/src/main/java/dev/multiprompt/companion/update/UpdateApkVerification.kt`

Update the model and the commit hash above in the same pull request, and run both commands. When `MBRU-407` changes `SessionBucketFilter.DISSOLVED`, update the model and the partition invariant in that same pull request.
