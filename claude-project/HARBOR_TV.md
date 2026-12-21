# Harbor for TV

A home screen for Android TV and Google TV, in the `tv/` module. It is its own design for the couch, not the phone's
grid, and it shares the phone app's account, sync groups and Firebase project.

## First launch

Select **Personalize my TV** to pick favorites, set up cloud sync when available, connect media servers,
or adjust Home. Press Back to return to the guide. **Go to Home** finishes setup. **Skip setup** goes
straight to the launcher. Existing TVs can open the guide from **Settings › Set up Harbor**.

## What it does

- **Navigation** — Select Home, Apps, or Discover with OK or Down. Back from a row returns to the active
  tab. Back again returns to Home. The time, date, Cast shortcut, and settings stay at the top.
- **Home** starts with favorites, then Continue watching and Next up when available, followed by the app grid.
  **Apps** opens the grid directly. **Discover** appears when Jellyfin or Seerr supplies recently added,
  trending, popular, or upcoming titles.
- **Favorites** — Choose Add to favorites on a new TV or the pencil at the end of the row. OK toggles a star.
  Change several apps in one visit, then press Back. Synced missing apps keep their place and installation shortcut.
- **App options** — Press OK to open an app. Hold OK to manage favorites, move, hide, or view app info.
  When moving, use left and right in favorites or all four directions in the grid. Press OK or Back to finish.
- **Settings** — The gear opens a side panel with Home screen, Media servers, Cloud sync, Hidden apps, and
  TV system settings. Home screen includes the clock, app names, theme, accent, background, dim and blur.
- The Cast icon beside the gear opens Chromecast receiver settings. On TVs without that screen, Harbor tries
  Android’s Cast settings and then the main system settings. The gear also offers **TV system settings**.
- **Continue watching** shows in-progress titles under favorites, read from the TV's Watch Next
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
./gradlew :tv:assembleOptimized    # optimized APK for the same .debug install, with its debug Firebase app ID
./gradlew :tv:assembleRelease      # signed with keystore.properties, like the phone app
./gradlew :tv:bundleRelease        # the .aab for Play's Android TV track
```

- Same application ID as the phone app, so both can live on one Play listing. Play keeps them apart because the TV
  manifest requires `android.software.leanback`.
- From 1.0.5-rc4, the TV version code is the phone code plus 100,000,000. This keeps the TV-only bundle
  above the mobile bundle on devices eligible for both. Play marked the earlier 1.0.5-rc3 TV release superseded.
- Releases: `harbor.yml` publishes the TV build of tag `vX.Y.Z` as its own GitHub release `tv-vX.Y.Z`
  (`HarborTV-vX.Y.Z.apk` and `.aab`), and each push to dev replaces `tv-dev-latest`. The phone app's updater never
  reads those releases, and it skips `HarborTV-*` assets anyway.

## Before it works end to end

1. **Firestore rules.** The live Harbor project already allows the owner to sync `tv/current` and its
   settings map. The repository adds stricter validation for server links and the app catalog. Deploy
   `firebase/firestore.rules` when setting up a new project.
2. **Play:** add the Android TV form factor in the Play Console (Test and release, Advanced settings, Form factors)
   and accept the TV guidelines. Upload `HarborTV-vX.Y.Z.aab` to the Android TV track. The workflow does not upload
   TV bundles to Play yet.
3. **Google sign-in on TV** uses the TV account chooser. Android 14+ TVs with Google Play services 2026W30
   or newer use Credential Manager first. Older TVs use Google Sign-In. Both use the same Firebase project and
   require a registered Android package and signing certificate, plus the web client ID. Email is also available.
   The CI-signed debug and optimized builds use the separate `com.ilieinc.harborlauncher.debug` registration
   and `HARBOR_FIREBASE_APP_ID_DEBUG`. Local debug keystores need their own certificate registration.

## Jellyfin and Seerr (optional)

Connect each TV in Settings → Media servers. A group can suggest a Jellyfin and a Seerr address through
`settings.jellyfinUrl` and `settings.seerrUrl`. Only HTTP(S) origins and the common /jellyfin, /seerr,
/jellyseerr and /overseerr paths are shared. Custom paths, query strings, fragments and embedded credentials
are excluded. A local connection can fill a missing suggestion. Changing a suggestion never redirects an
existing session. Confirming a disconnect clears that TV’s session and leaves the group suggestion available.
Jellyfin tokens, Seerr cookies, API keys and account names stay in private local storage (`harbor_tv_media`).
Harbor never sends media sign-ins to Firestore.

- Jellyfin (`tv/media/JellyfinClient.kt`): sign in with Quick Connect or user name and password. Home gets
  Continue watching (`/Users/{id}/Items/Resume`, merged in front of the Watch Next entries) and Next up
  (`/Shows/NextUp`). Selecting a card plays it in the chosen player: Wholphin (`wholphin://play?itemId=&position=`,
  the default), the official Jellyfin app (opens the app only; it has no item link) or any video player (stream URL;
  progress is not saved back). With Jellyfin connected, Watch Next entries from Wholphin and Jellyfin are dropped so
  items do not show twice.
- Seerr (`tv/media/SeerrClient.kt`): sign in with a Jellyfin account (`/api/v1/auth/jellyfin`) or an API key. Discover
  gets a Trending poster row, the top bar gets Search, and a title can be requested (TV shows: all seasons) or
  played when it is already on Jellyfin.
- The manifest allows cleartext HTTP, since home servers are usually `http://` on the LAN.
- Pure helpers (URL normalising, Jellyfin ids and ticks, player links, Seerr status) are in sync-core
  `tv/core/MediaServers.kt` with tests.

- Connecting: Harbor follows redirects itself (http to https included) and stores the address that finally
  answered. An address typed without a scheme tries https first for public names, http first for LAN ones.
- Jellyfin discovery uses its UDP broadcast on port 7359. The Seerr dialog first asks the connected Jellyfin
  server for the Wholphin plugin’s `/wholphin/seerrsettings` (older plugin builds use `/wholphin/settings`).
  Only the address is used, even if the plugin returns a login object. If unavailable it checks Seerr’s public status on
  port 5055 on the Jellyfin hosts and then the local network. A single suggestion fills an untouched address
  field. Multiple answers remain selectable. Android 17+ needs permission for local network access.
- Extra rows: Jellyfin Recently added (a show plays its next episode), Seerr Popular movies, Popular shows and
  Coming soon.

## Home button on Google TV

Google TV opens its own home screen on Home even when Harbor is the default launcher. The optional accessibility
service `home/HomeButtonService` (Settings → Home screen → Home button opens Harbor) watches the Home key without consuming it, so
holding Home still opens Google TV's panel. After a short press it opens Harbor, and for 2 s answers Google TV's
home screen coming to the front with Harbor again. It reads no window content. If the TV hides third-party
accessibility services, the settings row shows the adb commands. A Play release with this service needs the
Accessibility API declaration in Play Console.

## Known limits

- A local TV smoke test does not exercise a second TV, an authenticated server, or every Google TV firmware.
- Some Google TV devices always return to their own home screen when Home is pressed. Harbor can be launched
  from the app list or with its optional accessibility service.
- No Live TV channels or app preview channels yet.
- Jellyfin and Seerr were written against their public API docs and have not been tried against a real server yet.
