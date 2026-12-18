# Harbor for TV

A home screen for Android TV and Google TV, in the `tv/` module. It is its own design for the couch, not the phone's
grid, and it shares the phone app's account, sync groups and Firebase project.

## What it does

- **Home screen:** the clock and date over the wallpaper, a row of large favorites, and every app below in a grid of
  TV banners (apps without a banner get their icon on a tinted card). OK opens an app; holding OK opens its options:
  add to or remove from favorites, move, hide, app info.
- **Moving apps:** pick Move, then use the D-pad (left and right in favorites; all four directions in the app grid)
  and press OK or Back when done.
- **Settings** (gear in the top right): cloud sync, show app names, clock (system, 12 hour, 24 hour, hidden), theme,
  accent colour, darken and blur the wallpaper, hidden apps, and a shortcut to the TV's home app setting.
- **Continue watching:** a row above favorites with what you are in the middle of, read from the TV's Watch Next
  list (`TvContract.WatchNextPrograms`), where apps such as Wholphin publish. Google TV's own home screen only shows
  apps Google certified; Harbor shows every app that publishes. Needs the runtime permission `READ_TV_LISTINGS`
  (Harbor asks; if a TV shows no prompt: `adb shell pm grant com.ilieinc.harborlauncher android.permission.READ_TV_LISTINGS`).
  Read-only: a launcher cannot change other apps' entries. Opening an item uses the app's own intent, pinned to that
  app. Can be turned off in settings (synced). Google plans to retire this API in the second half of 2027 in favour
  of its Engage SDK; whether launchers can still read entries after that is unknown.
- **Apps listed:** apps with a TV launcher entry, plus sideloaded phone apps that only have an ordinary launcher entry.

## Sync

The TV signs in to the same account as the phone (Google first, email and password under "Other ways to sign in")
and registers as a device of form factor **TV**. TVs are kept apart from phones (Gabriel's choice, 2026-12-17): a
TV syncs only with the other TVs of its group, and phones' layouts, wallpapers and settings never reach it.

| What | Stored at | How |
|---|---|---|
| Favorites, app order, hidden apps, TV settings (names, clock, theme, accent, background, dim, blur) | `users/{uid}/groups/{groupId}/tv/current` | Three-way merge per item and per setting (sync-core `TvMerge`), pushed 3 seconds after a change and pulled live while Harbor runs |
| Wallpaper photo | `users/{uid}/groups/{groupId}/wallpaper/current` (+ chunks) | Same layout as a phone group's wallpaper. Picked on a TV with the system photo picker, scaled to TV resolution, stored as JPEG |

Backgrounds: five built-in gradients (Harbor, Dusk, Forest, Ember, Graphite) or the group's photo. TVs without a
photo picker app show only the built-in ones.

Each TV in a sync group shares the package names and labels of its launchable apps in the optional
`settings.appLabels` map (up to 500 entries). This includes apps that nobody has moved. Older layouts can
still show a missing favorite or ordered app by package name until another TV supplies its label.

A missing app keeps its spot with a cloud download icon. Press OK to open its Google Play page, or hold OK
to move or hide the tile. Google Play handles installation and device compatibility. Harbor replaces the tile
with local artwork when the package becomes launchable. The group keeps known apps until hidden or the group
is deleted. Phone layouts and Watch Next entries do not use the TV catalog.

## Building

```
./gradlew :tv:assembleDebug        # Harbor-TV.<version>.debug.apk, package com.ilieinc.harborlauncher.debug
./gradlew :tv:assembleRelease      # signed with keystore.properties, like the phone app
./gradlew :tv:bundleRelease        # the .aab for Play's Android TV track
```

- Same application ID as the phone app, so both can live on one Play listing. Play keeps them apart because the TV
  manifest requires `android.software.leanback`.
- versionCode is the phone's minus 100,000,000 (1_6xx_xxx_xxx), so every upload to the listing has its own code.
- Releases: `harbor.yml` publishes the TV build of tag `vX.Y.Z` as its own GitHub release `tv-vX.Y.Z`
  (`HarborTV-vX.Y.Z.apk` and `.aab`), and each push to dev replaces `tv-dev-latest`. The phone app's updater never
  reads those releases, and it skips `HarborTV-*` assets anyway.

## Before it works end to end

1. **Publish the rules:** `firebase/firestore.rules` gained the `tv/current` document. Until the new rules are
   published, a TV can sign in and join a group, but cannot save its favorites to the cloud.
2. **Play:** add the Android TV form factor in the Play Console (Test and release, Advanced settings, Form factors)
   and accept the TV guidelines. Upload `HarborTV-vX.Y.Z.aab` to the Android TV track. The workflow does not upload
   TV bundles to Play yet.
3. **Google sign-in on TV** uses Credential Manager, which needs a Google account on the TV. Email sign-in works
   everywhere.

## Jellyfin and Seerr (optional)

Both are off until connected in Settings, Media servers. Sign-ins (server address, Jellyfin token, Seerr session
cookie or API key) are kept only in the TV's private prefs (`harbor_tv_media`) and never go to Firestore.

- Jellyfin (`tv/media/JellyfinClient.kt`): sign in with Quick Connect or user name and password. Home gets
  Continue watching (`/Users/{id}/Items/Resume`, merged in front of the Watch Next entries) and Next up
  (`/Shows/NextUp`). Selecting a card plays it in the chosen player: Wholphin (`wholphin://play?itemId=&position=`,
  the default), the official Jellyfin app (opens the app only; it has no item link) or any video player (stream URL;
  progress is not saved back). With Jellyfin connected, Watch Next entries from Wholphin and Jellyfin are dropped so
  items do not show twice.
- Seerr (`tv/media/SeerrClient.kt`): sign in with a Jellyfin account (`/api/v1/auth/jellyfin`) or an API key. Home
  gets a Trending poster row, the top bar gets Search, and a title can be requested (TV shows: all seasons) or
  played when it is already on Jellyfin.
- The manifest allows cleartext HTTP, since home servers are usually `http://` on the LAN.
- Pure helpers (URL normalising, Jellyfin ids and ticks, player links, Seerr status) are in sync-core
  `tv/core/MediaServers.kt` with tests.

- Connecting: Harbor follows redirects itself (http to https included) and stores the address that finally
  answered. An address typed without a scheme tries https first for public names, http first for LAN ones.
- Finding servers: Jellyfin answers a UDP broadcast on 7359 ("Who is JellyfinServer?"). Seerr has no discovery,
  so the connect dialog probes port 5055 on the Jellyfin host, then the TV's /24 network (`/api/v1/status`).
- Extra rows: Jellyfin Recently added (a show plays its next episode), Seerr Popular movies, Popular shows and
  Coming soon.

## Home button on Google TV

Google TV opens its own home screen on Home even when Harbor is the default launcher. The optional accessibility
service `home/HomeButtonService` (Settings, "Home button opens Harbor") watches the Home key without consuming it, so
holding Home still opens Google TV's panel. After a short press it opens Harbor, and for 2 s answers Google TV's
home screen coming to the front with Harbor again. It reads no window content. If the TV hides third-party
accessibility services, the settings row shows the adb commands. A Play release with this service needs the
Accessibility API declaration in Play Console.

## Known limits

- Not run on a TV yet: it compiles and its sync-core logic is unit-tested.
- Some Google TV devices always return to their own home screen when Home is pressed. Harbor then still works as an
  app (it is listed among the TV's apps), but taking over the Home button there needs an accessibility service, which
  is not built.
- No Live TV channels or app preview channels yet.
- Jellyfin and Seerr were written against their public API docs and have not been tried against a real server yet.
