# Read and write Multibot daemon chats

Choose Settings → Hosts → Verify → Multibot daemon. Save the host without changing its pinned key. The existing Inbox and reader must show native daemon chats, send prompts through the daemon, queue, cancel, interrupt and spawn without a legacy transport, and use the composer's daemon commands, options, mentions and AI switching.

## Journey

`verify.yml` builds the real daemon at `bcdacf96c1e29d2c720bd58a9d5d07a34fcb7823` on GitHub. Only its two daemon/protocol workspace members are selected; their source and lockfile remain pinned. The disposable SSH user receives that binary, native synthetic transcripts and two harness stubs on `PATH`: an Antigravity stream stub that answers one turn and exits, and a Claude stub that holds the first turn for eight seconds so a second prompt meets the daemon's real busy queue. A stdin observer forwards unchanged requests to the real Rust binary, records them independently and puts the stubs on the daemon's `PATH`.

1. First connect the unchanged legacy fixture. Compare its host fingerprint and explicitly trust it before any authentication.
2. The saved host probes its own daemon: with `multibotd` installed on the fixture, the first session list after trust switches the host to the Multibot backend and shows the daemon chats. Require `Android antigravity` in All without editing the host. Only if the list is still legacy does the driver open Settings → Hosts → Verify, choose Multibot daemon and save without changing the pinned key.
3. Open Android antigravity. Require `NEWEST_ANDROID_215_antigravity` in the phone UI with no read-only label.
4. Append `LIVE_ANDROID_215` to its host transcript. Require the new text on the phone without refreshing.
5. Background the app, append another row and resume. Require `BACKGROUND_ANDROID_215` on screen. JVM lease tests separately prove first/last observer behavior.
6. Search for the initial page's oldest `History 40` turn. Scrolling to it must request an older page. Search for `OLDER_ANDROID_215` and require it on screen.
7. Send `DAEMON_ANDROID_216` from the composer. The daemon dispatches the Antigravity stub and the transcript append must show `AGY_STUB_REPLY_1` on the phone without a legacy transport.
8. Tap Interrupt session once the turn has ended. Require the daemon's own truth, `no active hosted process for session`, as the action error.
9. Archive `android-antigravity` in the daemon's archive store with the exact `ArchiveStore` schema, send `ARCHIVE_ANDROID_216`, require the daemon's archived rejection and require the draft to survive in the composer, then clear it.
10. Open Android claude and require `NEWEST_ANDROID_215_claude`. Send `FIRST_ANDROID_216`, and while the Claude stub still holds that turn send `QUEUED_ANDROID_216`; the daemon's busy queue must accept it with a queue id and the phone must show the queued row.
11. Tap `Delete queued message` on the queued row in the queued tray and require the queued row to leave while the held first turn still lands `CLAUDE_STUB_REPLY` in the transcript.
12. Start a new session, browse into the `multibot fixture 216` folder and choose it. The harness sheet must offer the six daemon agents with Antigravity present and no Hax or Kimi. Choose Antigravity and require the spawned chat to open under its folder title.
13. Inspect the host observer log for watches, unwatches, older offsets, sends with client request ids, the cancel, the interrupt, the spawn and only the daemon operations. Retain the binary digest, source SHA, raw request log, proof JSON and numbered screenshots/XML.
14. Open Android claude, type `/` and require the daemon's `android-wave` command row in the picker. Pick it and require the composer to hold `/android-wave `. Clear the field.
15. Type `/memory` and send. The daemon's command list marks it terminal-only, so the phone must show the terminal notice and dispatch no `send_prompt` for it. Clear the field.
16. Tap the composer's `+` so it becomes `×` and opens the inline chat options panel above the composer. It shows the model, effort and permission pills plus the equal-width `Add image`, `Add file`, `Switch AI` and `Workers (N)` quick actions. Pick effort High and permission Ask, close the panel with `×`, then send `OPTIONS_ANDROID_217`. The observer log must show that `send_prompt` carrying the real `options` object. Antigravity and Codex hide the pickers their agents do not support; the JVM matrix covers all six agents.
17. Send `> @multibot fixture 216 ignore this`. The primary prompt reaches the daemon but the quoted line must relay nothing. Then send `Please update MENTION_ANDROID_217 @multibot fixture 216` and require exactly one `send_cross_session` whose text carries that prompt and whose source is this chat.
18. Open Android codex, type `$` and require the daemon's `android-wave` skill row. Pick it and require the composer to hold `$android-wave `. Clear the field.
19. Open Switch AI on the idle codex chat and choose Antigravity. Require the daemon's switch acceptance toast and the codex history, `NEWEST_ANDROID_215_codex`, still on screen under the replacement chat while the previous chat leaves the open list.
20. Re-inspect the observer log for `list_commands`, `list_harnesses`, the switch request carrying a bounded handover context and the single cross-session send.

21. On first opening Android claude, the tool call renders as one quiet bordered row: the muted verb `Edited`, the slate-blue `config.json` chip and its `+`/`-` counts, with no status dot. Tap `Edited` to expand it. Require `TOOL_OUTPUT_218`, `+added` and `-removed`, expand the collapsed `Tasks · 0 of 1 verified` header and require the `Verify Wave 4 todos` checklist on the phone, then tap the tool row again to collapse it while the expanded output stays selectable. The fixture seeds native Claude Edit/TodoWrite calls and their tool results; the real daemon derives their rich blocks and diff counts.
22. Return to Android claude, open Session actions → Rename, replace Name with `Renamed Wave 4` and save. Require the new title on screen.
23. Open Session actions → Archive. Return to the list, switch the bucket to Hibernated, open `Renamed Wave 4` and require its existing `CLAUDE_STUB_MENTION_217` reply. Open Session actions → Restore, return to Inbox and require that chat there.
24. Check the raw daemon requests for `list_lifecycle_sessions`, the rename title, `archive_session` with `kill_process: false`, and `unarchive_session`. Independently check the saved title, cleared archive entry and surviving native transcript.

## Limits

All six wire agents and same-ID cross-host isolation are JVM-tested, as are the per-agent option capability matrix, dollar-trigger tokenizing, mention target resolution with quoted and fenced exclusion, the multibot upload root and handover context bounds. This journey drives two AI providers, not every provider's upstream harness. Antigravity answers instantly while Claude queues behind its held turn, so the journey does not claim queue depth limits, steering or cross-VPS mention delivery; the JVM tests cover the cross-host routing that a single fixture host cannot exercise. It does not claim legacy writes, shared unread state or lifecycle mutations. No daemon is installed on a user's host.
