# The Google feed (Discover) in Harbor

Swiping right from the first home screen page shows the Google feed, as on Pixel Launcher. The feed itself is the
Google app's overlay: Harbor only asks the Google app to show it.

## Why release builds need Harbor Feed

The Google app only attaches its feed to launchers it trusts: system apps, Google-signed apps and debuggable apps.

- **Debug builds** of Harbor (`Harbor-dev-...-debug.apk`, `com.ilieinc.harborlauncher.debug`) are debuggable, so
  they connect to the Google app directly. Nothing else to install.
- **Release builds** (`Harbor-v*.apk`) are not, so they connect through **Harbor Feed**
  (`com.ilieinc.harborlauncher.feed`), a small companion app in `harbor-feed/`. It is debuggable on purpose,
  connects to the Google app under its own name and forwards the overlay calls. It only relays binder calls (the feed
  runs in the Google app), so it does not slow Harbor down.

Lawnchair's own bridge, Lawnfeed, cannot be used: it only serves Lawnchair's package names.

## Without Harbor Feed: the Google app

When the Google app has not attached its overlay (no Harbor Feed on a release build, or the Google app refused), a
swipe right from the first page past 12% of the screen width opens the Google app, whose home screen is Discover
(`GoogleAppFeed.kt`, installed by `OverlayCallbackImpl.updateLauncherOverlay`). It follows the "Show feed" switch.

## Google Play build

Play installs are signed with Harbor's own key (Play App Signing with the uploaded key), so they trust Harbor Feed
from GitHub. The Play build shows the feed status row; without Harbor Feed it says swiping right opens the Google
app and links to the README's feed section. It never downloads or installs Harbor Feed itself (Play policy).

## Security

Harbor Feed only serves apps signed with the same key as itself, and Harbor only uses a Harbor Feed signed with the
same key as itself (`PackageManager.checkSignatures`). So both APKs must come from the same signing key: the same
GitHub release, or two releases built with the `HARBOR_KEYSTORE` secret set. Exception: Google Play re-signs the
Play build with its own key, so both sides also accept the certificates listed in `harbor-feed/.../HarborKeys.kt` and
`launcher/.../HarborSigningKeys.kt` (Harbor's key plus Play's app signing keys); keep the two lists in step.

## Setup on a phone

1. Install the Google app and sign in (it is preinstalled on Pixels).
2. Install `Harbor-v*.apk` and `HarborFeed-v*.apk` from the same GitHub release.
3. Harbor settings → Home screen → Feed: "Show feed" is on by default. "Feed provider" should say Harbor Feed.
4. Go to the home screen (or restart Harbor) and swipe right from the first page.

Harbor Feed has no icon in the app drawer; it shows up under Settings → Apps.

## Troubleshooting

Harbor settings → Home screen → Feed → **Feed status** says where the connection stands. Tap it to open Harbor
Feed's status screen: it shows the Google app version, has a "Test Google app connection" button (binds to the
Google app the same way the relay does) and lists Harbor Feed's recent activity (newest first).

- "Google app refused" in the log: the Google app does not accept Harbor Feed as a feed client.
- No "asked for the feed" line after swiping: Harbor never reached Harbor Feed.

- "Show feed" is greyed out with "Install Harbor Feed": Harbor Feed is missing or signed with another key.
- Swiping right does nothing: update the Google app, then force-stop Harbor and open it again.
  `adb logcat -s HarborFeed` shows whether the Google app accepted the connection.

## Building

```
./gradlew :harbor-feed:assembleRelease   # harbor-feed/build/outputs/apk/release/
```

It is signed with `keystore.properties` when present (like Harbor), otherwise with the debug key. The Harbor APK
workflow builds it for every tagged release and attaches it as `HarborFeed-<tag>.apk`.
