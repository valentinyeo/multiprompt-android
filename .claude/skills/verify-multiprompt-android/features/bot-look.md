# Appearance picker removed

Run `verify.yml` with `feature=bot-look.md`.

Open verify-session, then Session actions. Require Rename and forbid Bot look.
Dismiss the menu and require the reader composer and Session actions to remain
available, without a Robot verify-session description.

`bot-look-absent.json`, `bot-look-reader.json`, screenshots and
`bot-look-proof.txt` retain the action and result. Account appearance metadata
remains supported and is covered by AccountLayoutTest and BotLookStoreTest.
