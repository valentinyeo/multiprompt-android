# Inbox splits and buckets

Dispatch `verify.yml` with `feature=inbox-reminders.md` for bucket switching and reminders, `feature=session-favorites.md` (`pins_scroll=true`) for the signed Favorites split, or `feature=folder-bar.md` for the folder bar. The shared debug fixture seeds 43 inbox sessions with `verify-session` at a known position.

## Sub-features

- Bucket tabs: OPEN, WAITING and ARCHIVE, plus DISSOLVED for sessions the host retired.
- Splits: Frequent, Favorites and Proactive, shown as extra tabs in front of the workspace splits. Proactive lists only chats with proactive mode on; those rows carry a clock, and the chat header shows a tappable cadence chip. `Switch to Proactive workspace` in the palette opens it.
- Sidebar groups: with `Show sidebar groups` off in Settings or the command palette, every split is one flat list; `Pinned` and `Recents` headings stay only while a chat is pinned; in All they need a Multibot chat pinned there. Saved groups are kept and return when it is back on. `Switch to All workspace` in the palette opens the All split.
- Smart sections: with `Smart sections in All` on in Settings or the command palette, the All list splits into Unread, Active, Proactive and Idle, each chat sits in one of them, rooms sit in Active, and Idle starts collapsed. With it off, turning on one section shows only that one plus Active, and turning off the last one returns the flat list. A chat opened from Unread or Idle stays in that section until you switch away. Other splits, unread-only and search look the same. Read chats untouched for 24 hours fade in every split, whether this is on or off.
- Pins in All: `Pin to top` on a Multibot chat while All is open (row menu, chat menu or palette) puts it in `Pinned` above every section, in pin order, whatever its state. These pins stay on the phone, are separate from pins made in a workspace or Favorites, and never sync. Pinned chats never fade.
- Per-row affordances: Draft label, waiting question, bookmark dot, reminder chip.
- The inbox menu: Refresh, Session list actions, Settings and the reminder presets.

## How to get to it (user POV)

Open the app and land on Inbox. The bucket tabs sit above the session list; tapping one filters the list to that bucket. The inbox menu opens from the overflow button in the top bar. Settings holds the split switches (`Show Frequent split`, `Frequent as first tab`, `Show Favorites split`, `Show All split`, `Show Proactive split`); the last visible split cannot be turned off, and saving them needs an account, so the debug fixture cannot prove that path.

## Driving it with mpa

```bash
.claude/skills/verify-multiprompt-android/scripts/mpa launch --wait-text Inbox
.claude/skills/verify-multiprompt-android/scripts/mpa tap desc 'Session list actions'
.claude/skills/verify-multiprompt-android/scripts/mpa read --select text --value Archive
.claude/skills/verify-multiprompt-android/scripts/mpa proof --name inbox-archive --require-text Archive --forbid-text 'No sessions'
.claude/skills/verify-multiprompt-android/scripts/mpa screenshot inbox-archive
```

`read --select current` proves the selected tab carries the disabled current row, and `--select visible` with `--before` proves a row appeared only after the bucket switch. Compare the visible rows against a tmux read on the fixture host so the proof is filtered by the app and not by the fixture.

## Gotchas

- Splits are account layout, not debug state. Any split change needs the signed route and a pulled layout; a green debug run proves nothing about them.
- Bucket membership comes from `SessionBucketFilter`, whose partition the formal verifier checks. A row that shows in two buckets is a product bug, not a fixture quirk.
- Searching ignores splits, so a search result is never evidence that a split tab lists that session.
- The seeded session names are not unique across runs. Always find rows by exact name instead of assuming a position.
