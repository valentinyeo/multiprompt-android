# Desktop account workspaces on Android

Android uses the same schema-1 service as desktop: https://account.multiprompt.dev.
The older OIDC/encrypted-sync scaffolding is not this account. There is no service
credential in the APK, and schema-1 layout metadata is plaintext in D1 over HTTPS,
not an end-to-end encrypted vault. SSH keys, host trust, users and settings remain
local.

## Sign in

Workspaces → Sign in opens a system Custom Tab for Cloudflare Access email OTP.
The Worker verifies Access independently and returns only a two-minute one-use
code and random state. The exact release callback is
`dev.multiprompt.companion://auth/callback`; debug uses
`dev.multiprompt.companion.debug://auth/callback`, so installing debug does not
steal the release callback. Android checks state, endpoint, duplicate parameters
and pending-login expiry before exchanging with PKCE S256. Both cold-start and
warm callbacks go through the application singleton. Pending state/verifier/code
and the rotating device tokens are encrypted by the existing Android Keystore
AES-GCM SecretStore; OS backup is disabled. A custom scheme is not a verified app
link: interception cannot exchange the code without the verifier, but can deny
completion. The desktop loopback flow is unchanged.

Access tokens last ten minutes and are reused until their last minute. Network,
timeout, malformed-response, rate-limit and service failures retain credentials.
Only an explicit `invalid_grant` requires login again. A pending code exchange
can be retried with Refresh after a network error. Sign out clears local login
and best-effort revokes this device; another signed-in device can revoke it too.

## Workspaces and All Sessions

Workspaces show the account's exact names, array order and tabs, even when an SSH
host cannot be reached. Rename tab/workspace, workspace reorder, tab move/add and
Close tab change the account layout. Close tab never kills tmux; the session stays
in All Sessions. Reader's explicit End/Archive session actions retain their
existing SSH behavior. Inbox remains available for local attention/archive,
reminders and settings, but its workspace membership comes only from the account.

All Sessions lists the existing SSH inventory on **every saved profile**, without
Inbox/Waiting/archive filtering, including sessions outside the account layout.
Each row shows membership or “Not in a workspace”, with an Add/Move action.

Arrange splits lists each workspace with Archive. An archived workspace leaves the split strip and the Move to and Workspace colors pickers, and shows under Archived workspaces with Restore. The archive flag lives only on this phone, in the `workspaces` preferences, and never touches the account layout, its chats or any network payload; the account service accepts only `name` and `color`. If the selected workspace is archived, selection moves to a visible split.

Inbox shows gold stars synced with the laptop; signed-in account tabs offer Star/Unstar.
The ★ Favorites split stays just after All and shows only starred account sessions.
Android negotiates favorite metadata and preserves absent values without inventing stars.
Optional boolean `muted` on a tab hides that session from every Inbox split and unread count; it stays in the workspace list. Android sends `muted` in `X-Layout-Features` and never drops it on push.

Android declares the `groups`, `starred_groups` and `group_order` layout features. Optional per-tab
`group` is the desktop's regular group name; optional per-tab `starred_group` is its Favorites group name
(empty string for none, otherwise 1 to 64 UTF-16 units). Optional layout-level `group_order` is a unique
array of at most 16 group names in desktop sidebar order. The phone shows each desktop Favorites group as
a heading in the Favorites split and each regular group in the other splits, with groups sorted by
`group_order` (unlisted groups follow in list order). Android never edits these fields. A phone edit
replays only its own changes over the server layout, so `group`, `starred_group` and `group_order` keep
the desktop values; an absent field stays absent and is never sent as empty. `group_order` merges like
the desktop: the server order wins unless this device changed it, and then names the device did not know
are appended.

Frequent sits right after Favorites by default, or after All when Favorites is hidden. The synced `frequent_first` setting puts it first instead; an absent value means after Favorites. It includes sessions with input in the last 24 hours
(inclusive), or at least one look in the last six hours (inclusive). Future
values count. The order key is the latest interaction, the later of input and
the newest look, so a newer look outranks an older input.
Like other splits it follows newest-at-bottom; with that setting on, the newest
key is the bottom on-screen row. Selection uses stable IDs, not stored indices.
Old `used` stamps never qualify a session.

Android negotiates `X-Layout-Features: favorite,muted,used,visits,input`. Optional `input`
is a non-negative safe-integer Unix millisecond timestamp, merged by maximum
across pulls, conflicts and acknowledgements; omission preserves known input.
Composer sends, voice sends, reader commands and terminal keystrokes stamp both
`input` and legacy `used`. Input publishes immediately when the last synced input
is absent or more than 60 seconds older, otherwise it waits for another publish.
Plain opens, switches and automatic step-jumps stamp neither field.

Optional `visits` is a unique ascending array of at most eight non-negative
safe-integer Unix millisecond values. Only an explicit user open qualifies for a
look: ten uninterrupted foreground seconds in reader or terminal record the
front period's start time once. Step-jumps, restore, startup and automatic opens
never qualify. Backgrounding or changing sessions cancels pending dwell. Visits
merge by union, deduplication, ascending sort and newest-eight cap. New looks
persist and sync immediately, independently of input throttling.

`used` remains optional and merged by maximum for older apps. Its stamp-only
uploads retain the ten-minute throttle. Terminal input tracking uses the library's
modifier-reset hook after hardware or IME input, not its keyboard-output callback,
which also carries automatic remote-terminal query replies. Output, polling and
history browsing never stamp input.

Host mapping is device-local: 0 = Hetzner, 1 = Contabo UK, 2 = Inne CRO. Recognized,
unambiguous profiles are selected automatically; Host mapping lets the user choose
explicitly when labels are ambiguous. Host 0 must use the `valentin` outer tmux
profile. An inne tab is the existing valentin-owned tmux session whose pane SSHes
to inne: opening it does not spawn another inner SSH wrapper. Existing direct
`inne` and `agent` profiles, their keys/trust and their sessions still open from
All Sessions. Their separate user-owned tmux servers cannot be represented as
additional host-0 identities by the desktop's current schema; use the outer
valentin session for account tabs rather than pretending those servers are equal.
Missing host credentials are shown explicitly, never synthesized or auto-trusted.

Layout refreshes on resume and every 5 seconds while foregrounded, including in
the reader/terminal. Edits synchronously persist an account-scoped `{base,edited}`
diff before updating UI. GET rebases actual local fields over remote changes;
PUT sends `base_revision`. A 409 re-pulls and re-applies the diff, preserving remote
additions and not reviving deleted tabs with a stale rename. Edits during PUT are
rebased against its acknowledgement. Repeated conflicts/outages keep pending work
for the next poll or restart. Unchanged cache is never uploaded. Account logout
hides workspaces without deleting the cache or pending edits.

Legacy directory/folder workspace preferences and path-use counts are kept in
`WorkspaceStore`, but directory discovery no longer defines workspace membership
or populates the workspace screen. No automatic folder import occurs, even for an
empty account; the preserved data remains available for a future explicit import.
The new-session directory picker still picks the remote working directory, not a
workspace identity. Starting in an account workspace adds the new mapped tmux tab;
otherwise use All Sessions to add it.

## Verification

`./gradlew test assembleDebug lintDebug` with JDK 17 / SDK 36 / Gradle 9.5.1.
Account tests cover schema/ordering, edits, pulls, conflicts/deletions, in-flight
edits, restart persistence, host identity and auth PKCE/state/expiry/error handling.
Service tests execute the actual Worker with signed Access assertions and D1;
production verification checks non-mutating layout conflict, callback-bound code
exchange, refresh/revoke and current D1/API readback without logging credentials.
Actual phone OTP/Custom Tab dispatch and live SSH attachment need owner/device QA;
passing JVM tests and CI are not a claim that those interactions were exercised.
