# Avatar-free inbox and chat

Run `verify.yml` with `feature=robot-faces.md`. For the signed candidate, set
`released_robots=true` and `candidate=true`. For the published update, set
`released_robots=true` and `expected_commit` to the released SHA.

The isolated emulator imports its ephemeral SSH key and explicitly trusts its
fixture host. Require the Session row verify-session identity with no Robot description,
open it, require the reader title and Session actions without a decorative face,
then open the menu and require Remind Me… with no Bot look entry.

`robot-inbox.json`, `robot-chat-title.json`, `robot-menu.json`, screenshots,
recording, package identity and APK digest retain the signed proof.
`RobotFacesTest` additionally covers names, previews, unread badges, pinned order,
tap and long-press actions. `AvatarFreeUiTest` covers both reader header variants,
mention picking and room opening without faces. `SessionRowsTest` covers row
heights, stars, splits and synced pictures remaining stored but not rendered.
