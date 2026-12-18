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

Apps are matched by package name, so a favorite installed on only one TV stays in the group's list and shows up on
every TV that has the app. A TV group is an ordinary group: phones list it, with a TV icon for its devices.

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

## Known limits

- Not run on a TV yet: it compiles and its sync-core logic is unit-tested.
- Some Google TV devices always return to their own home screen when Home is pressed. Harbor then still works as an
  app (it is listed among the TV's apps), but taking over the Home button there needs an accessibility service, which
  is not built.
- No Live TV channels or app preview channels yet.
