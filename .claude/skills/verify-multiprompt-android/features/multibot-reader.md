# Read Multibot daemon chats

Choose Settings → Hosts → Verify → Multibot daemon. Save the host without changing its pinned key. The existing Inbox and reader must show native daemon chats.

## Journey

`verify.yml` builds the real daemon at `bcdacf96c1e29d2c720bd58a9d5d07a34fcb7823` on GitHub. Only its two daemon/protocol workspace members are selected; their source and lockfile remain pinned. The disposable SSH user receives that binary and native synthetic transcripts. A stdin observer forwards unchanged requests to the real Rust binary and records them independently.

1. First connect the unchanged legacy fixture. Compare its host fingerprint and explicitly trust it before any authentication.
2. Edit Verify using the real host form. Choose Multibot daemon and retain the trusted key.
3. Open Android antigravity. Require `NEWEST_ANDROID_215_antigravity` in the phone UI and the read-only label.
4. Append `LIVE_ANDROID_215` to its host transcript. Require the new text on the phone without refreshing.
5. Attempt a send. Require the truthful read-only error and no daemon mutation request.
6. Background the app, append another row and resume. Require `BACKGROUND_ANDROID_215` on screen. JVM lease tests separately prove first/last observer behavior.
7. Search for the initial page's oldest `History 40` turn. Scrolling to it must request an older page. Search for `OLDER_ANDROID_215` and require it on screen.
8. Return to Inbox and open Android claude. Require its newest native transcript text.
9. Inspect the host observer log for watches, unwatches, older offsets and only the read-only operations. Retain the binary digest, source SHA, raw request log, proof JSON and numbered screenshots/XML.

## Limits

All six wire agents and same-ID cross-host isolation are JVM-tested. This journey drives two AI providers, not every provider's upstream harness. It does not claim write support, shared unread state or lifecycle mutations. No daemon is installed on a user's host.
