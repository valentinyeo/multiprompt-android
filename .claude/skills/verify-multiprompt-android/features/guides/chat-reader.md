# Chat reader

Dispatch `verify.yml` with `feature=multibot-reader.md` for the daemon-backed reader, `feature=session-reader.md` for native send, Enter and Interrupt, or `feature=live-chat-freshness.md` for the newest host row appearing on the phone. Every chat journey first runs the shared real-size screen step against `live-real-2781`.

## Sub-features

- The reader top bar: Back, the title pill with the session name and worker count, and Session actions. It carries no version label.
- Transcript rendering: user and assistant rows, Markdown, tables, tool output, diffs and todos, with older pages loaded on scroll.
- The composer: Send, Stop while working, queued messages and cancel, `@` mentions and `/` skills.
- Pasting a copied image: Ctrl+V on a hardware keyboard, an image sent by the on-screen keyboard, or `Paste image` in the `+` menu uploads it as an attachment. Copied text wins when both are present, and shells never take images.
- Queued messages by keyboard: with a hardware keyboard, Up in an empty composer selects the bottom queued message, then the ones above it. Enter edits it, Ctrl+Enter sends it now, Delete removes it, and Escape, Down past the last row, or typing returns to the composer.
- Session actions: rename, favourite, archive and restore, search in chat, fork, terminal fallback.
- Fork: `/fork [title]` in the composer or `Fork chat` in Session actions opens a new chat from the last finished reply. The source chat stays as it was. Offered on Multibot agent chats, never on shells.
- Usage limits: `/usage-limits` in the composer, `Usage limits` in Session actions, or Settings opens the pooled 5-hour and weekly sheet. The command is never sent to the agent.
- Folded background updates: an old short reply to a worker, loop or cross-session message shrinks to `Background update · <first line>` once a newer reply arrives. Tapping the line opens it and `Collapse update` folds it again. The newest reply, replies to a person, problems, questions, rich content and search hits stay open. On by default, with a switch in Settings and in the command palette.

## How to get to it (user POV)

Open a chat from Inbox by tapping its row. The transcript opens at the newest row; scrolling up loads older pages. The composer sits at the bottom with the Send button, which becomes Stop while the chat is working. Session actions opens from the overflow button in the reader top bar.

## Driving it with mpa

```bash
.claude/skills/verify-multiprompt-android/scripts/mpa tap text verify-session
.claude/skills/verify-multiprompt-android/scripts/mpa read --wait-text 'Message verify-session'
.claude/skills/verify-multiprompt-android/scripts/mpa fill 'Message verify-session' 'verify-send'
.claude/skills/verify-multiprompt-android/scripts/mpa tap text Send
.claude/skills/verify-multiprompt-android/scripts/mpa proof --name reader-sent --require-text verify-send --forbid-text 'Not sent'
.claude/skills/verify-multiprompt-android/scripts/mpa screenshot reader-sent
```

`read --select editor-value` proves the composer holds exactly the expected draft. `--select draft` proves it while every menu is closed. `--wait-absent` proves the keyboard or a menu is gone. The independent side effect is a receipt on the fixture host, never the phone's own echo.

## Gotchas

- A server frame, a reader reply or a host receipt is not chat screen proof. The assertion is the phone's own text.
- The reader polls about every two seconds, so a live append that takes longer than eight seconds is a product failure, not a slow emulator.
- The terminal canvas is absent from UI dumps. Its keys need `mpa terminal` and their own receipt, not a tap that leaks into a neighbouring control.
- The real-size chat seeds an older cache position deliberately. If the newest reply does not render after open, that is the regression the step exists to catch.
- A final screenshot alone proves nothing. Keep the numbered pair, the proof JSON and the host receipt together.
