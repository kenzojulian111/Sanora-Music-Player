# Connected Services verification

Settings → Connected Services hosts the external Now Playing controls. Audio remains in the selected provider app. Local playback, search, queue and Signal Path remain local. No catalog or provider audio URLs are available in this configuration.

| Area | Status | Evidence and remaining work |
| --- | --- | --- |
| Shared UX | UX-IMPLEMENTED | Provider cards, profile confirmation, switch, cancel, disconnect. Account actions require public configuration. The external player is scoped to Settings. |
| Spotify | AUTH-IMPLEMENTED / BLOCKED | Spotify Authorization Library 2.1.0 request builder, browser PKCE, profile lookup, token refresh on reconnect and App Remote 0.8.0 compiled. Live authorization, account match, subscription and commands await developer registration. |
| YouTube Music | AUTH-IMPLEMENTED / BLOCKED | Credential Manager supports optional Google identity. No YouTube channel or library scope. The independent Android companion requires user notification access, disabled on the test phone. |
| Qobuz | BLOCKED | External handoff and generic session controls only. Official API access and playback approval required under section 12.2 of streaming.md. |

## Developer configuration

Use user Gradle properties or CI project properties. Supply only public identifiers. Rebuild after configuration.

- Set `SPOTIFY_CLIENT_ID` and `SPOTIFY_REDIRECT_HOST` (DNS host only). Register the exact HTTPS path `/spotify/callback` on this host with Spotify. Associate the host with com.sonora and the signing certificate through Android Digital Asset Links. Register the Android package and signing fingerprint with Spotify. Test with an entitled account allowed by the developer project.
- Set `GOOGLE_WEB_CLIENT_ID` for the Google project associated with the Android package and signing certificate. Google identity is independent of the account active in YouTube Music.

Spotify sends the code and verifier to Accounts, then requests the current profile from the Web API. Google identity uses the provider's signing certificates and checks signature, issuer, audience, expiry and nonce. Only confirmed records are written to the no-backup directory with a separate Android Keystore AES-GCM key per provider. Google ID tokens are discarded. Disconnect clears local credentials. Provider-side permissions can be managed in the provider account. Review policies and token handling before release.

## Redmi 2312DRA50G

Debug APK, instrumentation APK, app unit tests and lint completed. 77 unit tests passed. Lint reported 0 errors and 23 warnings. The installed com.sonora version code 2 rejected this checkout's version code 1. A temporary com.sonora.streamqa debug build passed StreamingTest and PlaybackUiTest.companionHandoffAndAccessAreExplicit (4 tests). Both temporary packages were removed. The final APK uses com.sonora.

Tests cover the PKCE reference vector and callback rejection, confirmation controls and encrypted fixture round trip, missing media metadata, disabled skip, supported play, session destruction and provider cards. The test session was synthetic. Real account switching, revocation, token refresh, artwork and provider playback remain unverified. No native streaming or provider release readiness is claimed.
