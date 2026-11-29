# Bot appearance compatibility

Android no longer draws decorative bot faces or pictures. The inbox, reader
header, mention picker and room rows retain their names and actions. The Bot look
picker is removed. Row heights, padding, stars and unread markers are unchanged.

Account `face`, `color` and `photo` fields remain readable and writable. Local
picture storage and shared appearance sync remain compatible. The eight-colour
palette and its validation helpers are unchanged; workspace colours still use it.

`AccountLayoutTest` proves the fields round-trip together. `BotLookStoreTest`
proves local storage and shared updates. `BotColourVisibilityTest` checks palette
values and validation. `AvatarFreeUiTest`, `InboxRowTest`, `RobotFacesTest` and
`SessionRowsTest` cover the remaining controls and absence of decorative faces.

The historical `robot-faces.md` journey name remains the signed release route.
It now opens an avatar-free session row and reader, checks their names and menu
actions, and forbids the former Robot description and Bot look entry.
