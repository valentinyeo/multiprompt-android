# Chat bar release notes path

Open a chat and check its top bar. The bar carries a circular Back button, a centred title pill with the session icon and name, and a circular Session actions button. It carries no version label. **Session actions → Release notes** opens **App updates**.

Dispatch `verify.yml` with `feature=reader-version.md`. The fixture is the hosted Claude chat used by `ai-switch.md`, so the same phone can send during a streamed reply after it returns from App updates.

1. Open `verify-session`. Require **Message verify-session**, exactly one node with the installed version as its text, and a title pill carrying the session name. Capture `reader-version`.
2. Require the chat bar to hold no node whose text is the installed version, and no node described as `Version <version>, open release notes`.
3. Open **Session actions**, choose **Release notes** and require **App updates**. Capture `reader-updates`.
4. Press Back, open the same chat again, then run the switch-and-stream path from `ai-switch.md`. A bug-fix replay rotates, backgrounds, switches chats and throttles the network on the first draft, then `break_it_stream_send` checks the follow-up was admitted before the streamed reply finished.

Inbox, settings and the live shell keep their own version labels. This journey proves the chat bar.
