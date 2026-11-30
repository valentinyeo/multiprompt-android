# Read and write Multibot daemon chats

Choose Settings → Hosts → Verify → Multibot daemon. Save the host without changing its pinned key. The existing Inbox and reader must show native daemon chats, send prompts through the daemon, queue, cancel, interrupt and spawn without a legacy transport.

## Journey

`verify.yml` builds the real daemon at `bcdacf96c1e29d2c720bd58a9d5d07a34fcb7823` on GitHub. Only its two daemon/protocol workspace members are selected; their source and lockfile remain pinned. The disposable SSH user receives that binary, native synthetic transcripts and two harness stubs on `PATH`: an Antigravity stream stub that answers one turn and exits, and a Claude stub that holds the first turn for eight seconds so a second prompt meets the daemon's real busy queue. A stdin observer forwards unchanged requests to the real Rust binary, records them independently and puts the stubs on the daemon's `PATH`.

1. First connect the unchanged legacy fixture. Compare its host fingerprint and explicitly trust it before any authentication.
2. Edit Verify using the real host form. Choose Multibot daemon and retain the trusted key.
3. Open Android antigravity. Require `NEWEST_ANDROID_215_antigravity` in the phone UI with no read-only label.
4. Append `LIVE_ANDROID_215` to its host transcript. Require the new text on the phone without refreshing.
5. Background the app, append another row and resume. Require `BACKGROUND_ANDROID_215` on screen. JVM lease tests separately prove first/last observer behavior.
6. Search for the initial page's oldest `History 40` turn. Scrolling to it must request an older page. Search for `OLDER_ANDROID_215` and require it on screen.
7. Send `DAEMON_ANDROID_216` from the composer. The daemon dispatches the Antigravity stub and the transcript append must show `AGY_STUB_REPLY_1` on the phone without a legacy transport.
8. Tap Interrupt session once the turn has ended. Require the daemon's own truth, `no active hosted process for session`, as the action error.
9. Archive `android-antigravity` in the daemon's archive store with the exact `ArchiveStore` schema, send `ARCHIVE_ANDROID_216`, require the daemon's archived rejection and require the draft to survive in the composer, then clear it.
10. Open Android claude and require `NEWEST_ANDROID_215_claude`. Send `FIRST_ANDROID_216`, and while the Claude stub still holds that turn send `QUEUED_ANDROID_216`; the daemon's busy queue must accept it with a queue id and the phone must show the queued row.
11. Long-press the queued row, tap Cancel message and require the queued row to leave while the held first turn still lands `CLAUDE_STUB_REPLY` in the transcript.
12. Start a new session, browse into the `multibot fixture 216` folder and choose it. The harness sheet must offer the six daemon agents with Antigravity present and no Hax or Kimi. Choose Antigravity and require the spawned chat to open under its folder title.
13. Inspect the host observer log for watches, unwatches, older offsets, sends with client request ids, the cancel, the interrupt, the spawn and only the daemon operations. Retain the binary digest, source SHA, raw request log, proof JSON and numbered screenshots/XML.

## Limits

All six wire agents and same-ID cross-host isolation are JVM-tested. This journey drives two AI providers, not every provider's upstream harness. Antigravity answers instantly while Claude queues behind its held turn, so the journey does not claim queue depth limits, steering or harness switching. It does not claim legacy writes, shared unread state or lifecycle mutations. No daemon is installed on a user's host.
