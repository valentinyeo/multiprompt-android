# Synced photo compatibility

Decorative photos no longer render in inbox rows. The account photo field,
local picture storage, sync publisher and validation remain unchanged.

`SessionRowsTest.lateSyncedPictureStaysStoredWithoutRendering` stores a generated
pink picture through the existing sync preference path and publishes a changed
photo revision. It requires the stored path to survive, zero pink picture pixels
in the existing row, and no Robot description. The before and after row captures
are retained by `tools/check-session-rows.sh` on GitHub-hosted runners.

`BotLookStoreTest`, `AccountLayoutTest` and the existing late-photo publisher
unit regression prove storage, serialized account compatibility and sync state.
This is not live desktop-to-phone photo delivery proof.
