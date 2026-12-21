# Harbor: Lawnchair with cloud sync

This tree is [Lawnchair](https://github.com/LawnchairLauncher/lawnchair) (branch `16-dev`), a Launcher3-based
launcher that follows the Pixel Launcher closely, plus **account-based cloud sync with sync groups** built on
Firebase. Everything added by this fork is listed under [What was added](#what-was-added); the rest is upstream.

Harbor's application ID is `com.ilieinc.harborlauncher` (debug builds add `.debug`). Firebase ties an Android app to its
package name, so register exactly that.

## Status: read this first

| Piece | State |
|---|---|
| `sync-core` (sync decisions, groups, chunking, hashing, compatibility) | **Built and tested**: 49 unit tests pass (`sync-core/src/test`). |
| Android code (`launcher/src/com/ilieinc/harborlauncher/sync/`, the settings screen, hooks) | **Written, not compiled, not run on a device.** It was written in an environment that could not download the Android Gradle Plugin or SDK. It was checked statically: the Groovy build scripts parse, the version catalog and resources are valid, every Lawnchair API it calls was verified to exist, and the Kotlin has no syntax errors. Expect to fix a few compile errors on the first real build. |
| `firebase/firestore.rules` | **Not tested** (no emulator was available). |
| Dependency versions (Firebase BOM 34.3.0, Credential Manager 1.5.0, Google ID 1.1.1) | Pinned from memory of the last releases I knew. Bump them if Gradle cannot resolve them; the code only uses long-stable APIs. |

## Setting up Firebase

1. Create a Firebase project and add an **Android app** with your application ID (`com.ilieinc.harborlauncher`, and
   `com.ilieinc.harborlauncher.debug` too if you install debug builds). Add the signing key's SHA-1 (needed for Google
   sign-in only):
   `keytool -list -v -keystore ~/.android/debug.keystore -alias androiddebugkey -storepass android -keypass android`
2. **Authentication → Sign-in method**: enable *Email/Password*, and *Google* if you want it. For Google, copy the
   *Web client ID* from the Web SDK configuration.
3. **Firestore Database**: create a database, then publish the rules in `firebase/firestore.rules`
   (paste them in the console's Rules tab, or `cd firebase && firebase deploy --only firestore:rules`).
   Republish them whenever they change. (The 2026-11-29 rules add the device `formFactor` field. With older rules the
   app notices the rejection and writes device records without it, so sync keeps working, but device types are not
   shared until the rules are republished. The 2026-11-30 rules add the group wallpaper; with older rules wallpaper
   sync shows "needs the updated Firestore rules" and the layout keeps syncing.)
   Skipping this step makes sync fail even though sign-in works: the Firestore SDK reports it as "offline".
   Harbor checks the project when that happens and says "Cloud Firestore is not set up" instead.
4. Copy `firebase.properties.example` to `firebase.properties` (git-ignored) and fill it in. The three values are in
   the `google-services.json` you can download from the console: `project_info.project_id`,
   `client[0].client_info.mobilesdk_app_id` (appId) and `client[0].api_key[0].current_key` (apiKey).
   No `google-services` Gradle plugin is used. With no `firebase.properties` the launcher still builds and runs,
   and the Cloud sync screen says it is not set up.

## Building

Needs JDK 21 and the Android SDK that Lawnchair's `build.gradle` asks for (compileSdk 37.2, build-tools 37.0.0).
Fetch the submodule first: `git submodule update --init --depth 1`.

```
./gradlew assembleLawnWithQuickstepHarborDebug
```

The `harbor` flavor is the default channel, with its own application ID so it installs next to official Lawnchair.
To use the launcher, set it as the default Home app.

## Using it

Settings → **Cloud sync** → sign in.

* A **sync group** is a set of devices that share one home screen layout and one set of launcher settings, for
  example "Work phone" or "Tablet". A device is in **one group at a time**; moving it leaves the old group.
  Different groups are completely independent, so a tablet can keep a different layout from your phones.
* The first device creates a group, which uploads its layout. On another device, sign in and join that group. You are
  asked whether to **use the group's layout** (this device's current layout is saved so you can restore it) or
  **keep this device's layout** (it replaces the group's).
* After that it is automatic. The card at the top of Settings › Cloud sync says whether the device is up to date,
  syncing, waiting to apply an update from another device, paused, or has a problem, with the one action that fits.
* Each group has its own page (tap it in the list): when and from which device it last synced, its devices with their
  type (phone, foldable, tablet) and last-seen time, and rename, leave and delete.
* **Device types.** Each device records whether it is a phone, a foldable or a tablet. New groups get a name for the
  device's type ("Phones", "Foldables", "Tablets"), the best-matching group is suggested first, and joining a group of
  another type asks first (you can still mix; the layout is re-fitted to each screen).
* **First-run setup.** Choose whether to make Harbor the default home app. Keep the current layout, import
  screenshots or a recording, or sign in and join a sync group. A new group can also start from an import.
  Use **Skip setup** at any time. **Settings › Cloud sync › Run setup again** works even when signed out.
  Updating an existing installation does not reopen setup.
* **Search history.** In drawer search, touch and hold a recent query or a recently opened app and choose
  **Remove from recents**. This affects just this device. The app stays installed and can appear again on its
  next launch. The arrow beside a query lets you edit it.
* **Cloud backups** are restore points saved to your account, separate from the live sync copy. **Back up now**
  saves this device's layout and settings (you can name it). Each backup in the list shows the device, date and
  group; tap one to **Restore** it (the launcher restarts, and the restored layout then becomes the group's layout)
  or **Delete** it. The newest 10 are kept; automatic backups are removed before ones you made yourself.
* **Back up before replacing changes** (on by default) also makes an automatic cloud backup when a sync is about to
  overwrite unsynced edits on this device, and before a restore replaces the current layout.

## How it behaves

* **What syncs**: the home screen layout (apps, folders, widgets, dock) and launcher settings, using Lawnchair's own
  backup format (layout database, preferences, icon overrides).
* **Wallpaper** (Cloud sync › Wallpaper, on by default): each group shares one home and lock screen wallpaper.
  * Harbor notices a new wallpaper through Android's wallpaper ids. To upload one set anywhere (Wallpaper & style,
    Photos, ...) it needs permission to read the wallpaper; without it, **Choose a wallpaper to share** sets a photo
    from the photo picker and shares it. The Play Store build has no such permission, so it always uses the picker.
  * The image is uploaded uncropped (JPEG, at most 3200 px on the long side and 4 MB) and each device fits it to its
    own screen, so a phone and an unfolded foldable both fill their screens.
  * The lock screen follows the home screen unless it has its own wallpaper, which then syncs separately.
  * Live wallpapers are apps and a launcher cannot set them: other devices show **Set live wallpaper: …**, which
    opens the system preview (or the Play Store if the app is missing).
  * The most recent change wins. A device joining a group takes the group's wallpaper.
* **Restoring on a different device** goes through Launcher3's restore path: the layout is re-fitted to that device's
  grid, and widgets may need to be re-added. Apps that are not installed stay in their place as greyed-out
  placeholders with their real icon (like a new Pixel restoring apps): tapping one offers to open its Play Store page
  or remove it, and it turns into the real app once installed. Placeholders sync like any other icon, so a
  device that lacks an app does not remove it from the group's layout.
* **When it syncs**: local edits are pushed a few seconds after you stop, and when you leave the launcher. A newer
  layout from another device is applied immediately if it arrives right after you open the launcher, otherwise when
  you leave it. Applying restarts the launcher, which is why it never happens in the middle of use.
* **Conflicts**: if both sides changed, the most recent edit wins and the overwritten layout is kept; **Restore my
  previous layout** brings it back and makes it the group's layout again.
* **Safety**: a payload from a newer app version is refused instead of misread; the downloaded bytes are
  hash-checked; the first sync of a device that already has a layout always asks before overwriting anything.

## Limits worth knowing

* **Gesture navigation and Recents**: no third-party launcher gets the Pixel's system-level swipe-up/Recents
  integration. Lawnchair works around parts of this; see its documentation for what is possible on your Android version.
* Data is protected by your account and Firestore rules, but it is **not end-to-end encrypted**: it contains the
  packages on your home screen, your launcher preferences and, with wallpaper sync on, your wallpaper images.
* A device that is offline keeps working and catches up the next time it is online.

## What was added

| Path | Purpose |
|---|---|
| `sync-core/` | Pure Kotlin: `SyncDecider`, group rules (`Groups.kt`), chunking/hash/fingerprint, payload metadata, backup rules (`Backups.kt`). Unit-tested. |
| `launcher/src/com/ilieinc/harborlauncher/sync/` | `CloudSyncManager` (policy), `CloudStore` (Firestore), `BackupStore` (cloud backups), `AuthManager`, `CloudBackup` (adapter over `HarborBackup`), `LocalFingerprint`, `SyncPrefs`. |
| `launcher/src/com/ilieinc/harborlauncher/ui/preferences/destinations/CloudSyncPreferences.kt`, `CloudBackupSection.kt` | The settings screen and its Cloud backups section. |
| `launcher/res/values/strings_cloud_sync.xml`, `drawable/ic_cloud_sync.xml` | Strings and icon. |
| `firebase/` | `firestore.rules`, `firebase.json`. |
| `build.gradle`, `settings.gradle`, `gradle/libs.versions.toml` | Firebase dependencies, `harbor` flavor, `firebase.properties` handling, `sync-core` module. |
| `ModelDbController.java` | A change listener, fired on layout writes. |
| `HarborApp`, `HarborLauncher`, `PreferenceActivity`, navigation/dashboard | Small hooks and the new menu entry. |

## Licensing

Lawnchair's `LICENSE.txt` is Apache-2.0, but 12 source files carry GPL-3 headers. For a private fork you use
yourself that is fine; if you ever distribute builds, the GPL obligations apply to the combined work. Keep
`LICENSE.txt` and Lawnchair's attribution in the tree.
