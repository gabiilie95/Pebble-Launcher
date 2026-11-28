# Harbor

Harbor is an Android home screen app that aims to feel like the Pixel Launcher, with extra features on top:

- **Cloud sync** of your home screen layout and launcher settings across devices, through your own Firebase
  project, with **sync groups** (for example "Phone" and "Tablet", each with its own layout).
- **Cloud backups**: named restore points you can roll back to.
- **Layout import** from screenshots or a screen recording of another launcher.
- **At a Glance** with weather, upcoming events, alarms, Do Not Disturb and running timers.
- Pixel-style home screen, app drawer, dock search bar, themed icons and Material You colours.

## Download

APKs are on the [Releases page](https://github.com/gabiilie95/Pebble-Launcher/releases). `dev-latest` is the newest
debug build of the `dev` branch; tagged releases (such as `v0.1.0-rc1`) are release builds.

## Building

```
bash claude-project/setup-android-sdk.sh
./gradlew assembleLawnWithQuickstepHarborDebug
```

Cloud sync setup is described in [claude-project/HARBOR_SYNC.md](claude-project/HARBOR_SYNC.md). Project notes,
decisions and status are in [claude-project/PROJECT_NOTES.md](claude-project/PROJECT_NOTES.md).

## Credits and licence

Harbor is an independent project and is not affiliated with Google or the Lawnchair team.

It is built on [Lawnchair](https://github.com/LawnchairLauncher/lawnchair), which is in turn built on Launcher3 from
the Android Open Source Project. Their code is used under the Apache License 2.0 (see [LICENSE.txt](LICENSE.txt));
a few files carry GPL-3.0 headers and stay under that licence. See [NOTICE.md](NOTICE.md) for details.
