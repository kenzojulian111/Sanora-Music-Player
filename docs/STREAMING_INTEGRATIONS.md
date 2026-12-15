# Connected services · 1.2.1 source review

[LibraryBrowseScreen](../app/src/main/java/com/sonora/ui/library/LibraryBrowseScreen.kt) displays [StreamingSearch](../app/src/main/java/com/sonora/ui/library/StreamingSearch.kt) on the Search screen. The following table covers that screen. The [hybrid streaming proposal](streaming.md) describes a broader design.

| Provider | Search destination | Open device checks |
| --- | --- | --- |
| YouTube Music | Search terms or a supported video link | Sign-in, playback and session controls |
| Spotify | Search terms or a supported track link | Account handoff and playback entitlement |
| Qobuz | Album, track or playlist link for the widget | Link handling and playback entitlement |

The embedded player restricts main-frame navigation to the selected HTTPS host. Playback depends on the provider and browser session. Room 8 also supports [imported playlist storage](README.md#library-upgrades). A saved playlist alone cannot establish live playback access.

The optional MediaSession companion controls an external active session after Android notification access is granted. Disconnect clears the selection. Android settings govern permission revocation. Full-track entitlement, live sign-in and streaming through SONORA's native decoder remain unverified. The live YouTube Music test was skipped in the Phase 13 run.
