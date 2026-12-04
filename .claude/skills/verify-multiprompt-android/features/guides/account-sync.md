# Account sync

Dispatch `verify.yml` with `feature=signed-out-sync.md` to prove the signed-out state, or `feature=settings-navigation.md` and `feature=session-settings.md` for the signed account routes. Sync itself needs an account, the account servers and the host-sync capability, so the debug fixture cannot complete a real sync.

## Sub-features

- The session menu row: `Sign in to sync` when signed out, `Sync: signed in — sign out` when signed in.
- The sign-in handoff: the browser opens the account page, the app receives the callback with PKCE, then device keys are approved.
- Synced state: hosts, workspaces, groups, session metadata, favourites, inbox splits, unread boundaries, waiting sessions and favicon hashes.
- Conflict resolution: last-writer-wins per entity, a tombstone wins on an equal clock, and favicon hashes merge by maximum.
- The update card and the published-APK manifest, which share the account release channel.

## How to get to it (user POV)

Open a chat, tap Session actions, then More. While signed out the row reads `Sign in to sync`; tapping it hands off to the browser. After the callback and the device approval, the same row reads `Sync: signed in — sign out`, and the synced layout, favourites and splits appear on the phone without a desktop.

## Driving it with mpa

```bash
.claude/skills/verify-multiprompt-android/scripts/mpa tap text verify-session
.claude/skills/verify-multiprompt-android/scripts/mpa tap desc 'Session actions'
.claude/skills/verify-multiprompt-android/scripts/mpa tap text More
.claude/skills/verify-multiprompt-android/scripts/mpa proof --name reader-sync --require-text 'Sign in to sync' --forbid-text 'Sync: signed in' --note SIGNED_OUT_SYNC_MENU_OK
.claude/skills/verify-multiprompt-android/scripts/mpa screenshot reader-sync
```

The signed route uses the device-approval fixture, which runs the real browser callback and PKCE exchange and then verifies both device keys with independent SSH clients. Prove the merge rules with the formal verifier instead of trying to reach them from the phone:

```bash
python3 .claude/skills/formal-verify-sync/scripts/check_invariants.py
```

## Gotchas

- A debug run proves the signed-out row only. Production email OTP, the account layout and a real push stay uncovered and must be reported as such.
- Favourites, splits and reminders are saved only with an account layout. A debug tap that appears to save them is a local cache write, not sync proof.
- The merge is last-writer-wins by effective clock, and a tombstone wins a tie. A deleted host or workspace reappearing after sync is a merge bug, so check it with the formal verifier before touching the UI.
- `node tools/verify-published.mjs android-latest` checks the manifest of the published APK, not the running app. It is release proof, not sync proof.
