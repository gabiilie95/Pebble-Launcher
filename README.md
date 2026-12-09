<div align="center">

<img src="docs/assets/harbor-banner.svg" alt="Harbor: a Pixel-style Android launcher that follows you across devices" width="100%">

<br>

[![Latest release](https://img.shields.io/github/v/release/gabiilie95/Pebble-Launcher?include_prereleases&sort=semver&style=for-the-badge&logo=github&label=release&color=1597A0)](https://github.com/gabiilie95/Pebble-Launcher/releases)
[![Dev build](https://img.shields.io/github/actions/workflow/status/gabiilie95/Pebble-Launcher/harbor.yml?branch=dev&style=for-the-badge&logo=githubactions&logoColor=white&label=dev%20build)](https://github.com/gabiilie95/Pebble-Launcher/actions/workflows/harbor.yml)
[![License](https://img.shields.io/badge/license-Apache%202.0-0B3D5C?style=for-the-badge)](LICENSE.txt)
<br>
[![Android 8.0+](https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=for-the-badge&logo=android&logoColor=white)](#-install)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.4-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-4285F4?style=for-the-badge&logo=jetpackcompose&logoColor=white)](https://developer.android.com/compose)
[![Firebase](https://img.shields.io/badge/Firebase-sync-FFCA28?style=for-the-badge&logo=firebase&logoColor=black)](claude-project/HARBOR_SYNC.md)

**The Pixel Launcher look and feel, on any Android phone, with your home screen synced to the cloud.**

Built on [Lawnchair](https://github.com/LawnchairLauncher/lawnchair) and AOSP Launcher3, used under the Apache
License 2.0. Thank you to the Lawnchair team. [Credits](#-credits-and-licence)

[⬇️ Download](https://github.com/gabiilie95/Pebble-Launcher/releases) ·
[✨ Features](#-features) ·
[📲 Install](#-install) ·
[🛠️ Build from source](#%EF%B8%8F-build-from-source)

</div>

---

## ✨ Features

<table>
<tr>
<td width="50%" valign="top">

### 📱 Pixel Launcher, everywhere
Pixel-style home screen, dock, folders and swipe-up app drawer, with themed icons, Material You colours and
notification dots.

</td>
<td width="50%" valign="top">

### 🌤️ At a Glance
Date, weather, your next calendar event, alarms, running timers, Do Not Disturb, Now Playing and charging status,
right on the home screen.

</td>
</tr>
<tr>
<td valign="top">

### 🔎 One search for everything
The dock search bar opens Harbor's own search: apps, contacts, shortcuts, settings, files, a calculator, recent
searches and web suggestions.

</td>
<td valign="top">

### ☁️ Cloud sync across devices
Sign in with Google and your layout and settings follow you. **Sync groups** keep different layouts apart, for
example one for your phones and one for your tablet.

</td>
</tr>
<tr>
<td valign="top">

### 🛟 Cloud backups
Named restore points saved to your account. Harbor also backs up automatically before a sync or restore would
replace unsynced changes.

</td>
<td valign="top">

### 📸 Import your old home screen
Take screenshots (or a screen recording) of your old launcher and Harbor rebuilds the layout: pages, dock and
folders. Offered on first run, and any time in Settings.

</td>
</tr>
<tr>
<td valign="top">

### 📰 Google Discover feed
Swipe right from the first page for the Google feed, just like on a Pixel. Release builds use the small
**Harbor Feed** companion app ([details](#-discover-feed)).

</td>
<td valign="top">

### 🔔 Built-in updates
Harbor checks GitHub Releases in the background, notifies you of a new version and installs it in a tap.

</td>
</tr>
</table>

## 🖼️ Screenshots

<div align="center">

| Home screen | App drawer | At a Glance | Cloud sync |
|:---:|:---:|:---:|:---:|
| _coming soon_ | _coming soon_ | _coming soon_ | _coming soon_ |

</div>

<!-- To add screenshots: put PNGs in docs/screenshots/ and replace "_coming soon_" with
     <img src="docs/screenshots/home.png" width="200"> -->

## 📲 Install

1. Open the [**latest release**](https://github.com/gabiilie95/Pebble-Launcher/releases) and download both APKs
   from the **same release**:
   - `Harbor-v….apk`: the launcher.
   - `HarborFeed-v….apk`: the companion app for the Google Discover feed (optional, only needed for the feed).
2. Install them. Android will ask you to allow installs from your browser or file manager the first time.
3. Press the home button and choose **Harbor**, or set it in **Settings → Apps → Default apps → Home app**.
4. Optional: Harbor offers to import your old home screen from screenshots. Then open **Settings → Cloud sync** to
   sign in and sync.

> [!TIP]
> Want the bleeding edge? The [`dev-latest`](https://github.com/gabiilie95/Pebble-Launcher/releases/tag/dev-latest)
> pre-release is the newest debug build of the `dev` branch. Debug builds connect to the Google feed directly, so they
> don't need Harbor Feed, and they install next to the release build.

> [!NOTE]
> Harbor and Harbor Feed must be signed with the same key, so always take them from the same release. The feed itself
> needs the Google app.

### Good to know

- **Recents and gesture navigation** stay with your phone's own launcher. Android only lets the system launcher
  handle them (unless you are rooted).
- **Google-only At a Glance cards** (flights, packages, commute) come from a private Google service. Harbor can show
  them by reading the Google app's At a Glance widget.
- Harbor is in **early pre-release** (`v0.1.0` release candidates). Expect rough edges and please report them in
  [Issues](https://github.com/gabiilie95/Pebble-Launcher/issues).

## 📰 Discover feed

Swipe right from the first home screen page for the Google Discover feed. It needs the Google app.

- **Debug builds** (`dev-latest`) show the feed directly.
- **Release builds**, from GitHub or Google Play, show the swipe-in feed through the free **Harbor Feed** companion
  app. Get `HarborFeed-v….apk` from the [latest release](https://github.com/gabiilie95/Pebble-Launcher/releases).
  The Play version and the GitHub releases share one signing key, so Harbor Feed works with both.
- **Without Harbor Feed**, swiping right opens Discover in the Google app instead.

Harbor Feed has no icon. **Settings → Home screen → Feed status** shows whether the feed is connected.

## 🛠️ Build from source

You need **JDK 21** and the Android SDK (`platforms;android-37.2`, `build-tools;37.0.0`). The setup script installs
the SDK, fetches the submodule and writes `local.properties`:

```bash
git clone https://github.com/gabiilie95/Pebble-Launcher.git
cd Pebble-Launcher
bash claude-project/setup-android-sdk.sh

./gradlew assembleLawnWithQuickstepHarborDebug     # Harbor, debug build
./gradlew :harbor-feed:assembleRelease             # Harbor Feed companion
./gradlew :sync-core:test                          # sync logic unit tests
```

Harbor lands in `build/outputs/apk/` and Harbor Feed in `harbor-feed/build/outputs/apk/`. Cloud sync is off until you add your own Firebase project: copy
`firebase.properties.example` to `firebase.properties` and follow [HARBOR_SYNC.md](claude-project/HARBOR_SYNC.md).

<details>
<summary><b>📚 More docs</b></summary>

| Doc | What's in it |
|---|---|
| [HARBOR_SYNC.md](claude-project/HARBOR_SYNC.md) | Firebase setup, sync groups, backups and how syncing behaves |
| [LAYOUT_IMPORT.md](claude-project/LAYOUT_IMPORT.md) | Importing a home screen from screenshots or a recording |
| [FEED.md](claude-project/FEED.md) | The Google feed and the Harbor Feed companion |
| [PIXEL_PARITY.md](claude-project/PIXEL_PARITY.md) | Pixel Launcher features: done, planned and impossible |
| [PROJECT_NOTES.md](claude-project/PROJECT_NOTES.md) | Decisions, status and next steps |

</details>

## 🧩 Project layout

| Path | What it is |
|---|---|
| `launcher/src/com/ilieinc/harborlauncher/` | Harbor's app code (Kotlin): sync, layout import, At a Glance, search, updates |
| `sync-core/` | Pure Kotlin sync logic with unit tests |
| `harbor-feed/` | The Harbor Feed companion app |
| `firebase/firestore.rules` | Firestore security rules |
| `src/`, `quickstep/` | The Launcher3 core |

## 💛 Support Harbor

Harbor is free and always will be: no ads, no paywalls, nothing locked. If you'd like to say thanks, you can
[**buy me a coffee on Ko-fi**](https://ko-fi.com/gabiilie95). Tips are optional and unlock nothing. On the Google Play
version you can also tip from **Settings → About → Support Harbor**.

## 🙏 Credits and licence

Harbor is created and developed by **Gabriel Ilie** ([@gabiilie95](https://github.com/gabiilie95)). It is an
independent project and is not affiliated with Google or the Lawnchair team.

It is built on [Lawnchair](https://github.com/LawnchairLauncher/lawnchair) by the Lawnchair team, which is in turn
built on Launcher3 from the Android Open Source Project. Their code is used under the **Apache License 2.0** (see [LICENSE.txt](LICENSE.txt));
a few files carry GPL-3.0 headers and stay under that licence. See [NOTICE.md](NOTICE.md) for details.

<div align="center">
<br>
<img src="docs/assets/harbor-icon.svg" width="64" alt="Harbor icon">
<br>
<sub>Made with ⛵ by <a href="https://github.com/gabiilie95">@gabiilie95</a></sub>
</div>
