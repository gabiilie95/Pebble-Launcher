# Harbor: Lawnchair with cloud sync

This tree is [Lawnchair](https://github.com/LawnchairLauncher/lawnchair) (branch `16-dev`), a Launcher3-based
launcher that follows the Pixel Launcher closely, plus **account-based cloud sync with sync groups** built on
Firebase. Everything added by this fork is listed under [What was added](#what-was-added); the rest is upstream.

Harbor's application ID is `io.github.gabiilie95.harbor` (debug builds add `.debug`). Firebase ties an Android app to its
package name, so register exactly that.

## Status: read this first

| Piece | State |
|---|---|
| `sync-core` (sync decisions, groups, chunking, hashing, compatibility) | **Built and tested**: 49 unit tests pass (`sync-core/src/test`). |
| Android code (`lawnchair/src/app/lawnchair/sync/`, the settings screen, hooks) | **Written, not compiled, not run on a device.** It was written in an environment that could not download the Android Gradle Plugin or SDK. It was checked statically: the Groovy build scripts parse, the version catalog and resources are valid, every Lawnchair API it calls was verified to exist, and the Kotlin has no syntax errors. Expect to fix a few compile errors on the first real build. |
| `firebase/firestore.rules` | **Not tested** (no emulator was available). |
| Dependency versions (Firebase BOM 34.3.0, Credential Manager 1.5.0, Google ID 1.1.1) | Pinned from memory of the last releases I knew. Bump them if Gradle cannot resolve them; the code only uses long-stable APIs. |

## Setting up Firebase

1. Create a Firebase project and add an **Android app** with your application ID (`io.github.gabiilie95.harbor`, and
   `io.github.gabiilie95.harbor.debug` too if you install debug builds). Add the signing key's SHA-1 (needed for Google
   sign-in only):
   `keytool -list -v -keystore ~/.android/debug.keystore -alias androiddebugkey -storepass android -keypass android`
2. **Authentication → Sign-in method**: enable *Email/Password*, and *Google* if you want it. For Google, copy the
   *Web client ID* from the Web SDK configuration. GitHub, Microsoft and Apple are optional; see
   [GitHub, Microsoft and Apple sign-in](#github-microsoft-and-apple-sign-in).
3. **Firestore Database**: create a database, then publish the rules in `firebase/firestore.rules`
   (paste them in the console's Rules tab, or `cd firebase && firebase deploy --only firestore:rules`).
4. Copy `firebase.properties.example` to `firebase.properties` (git-ignored) and fill it in. The three values are in
   the `google-services.json` you can download from the console: `project_info.project_id`,
   `client[0].client_info.mobilesdk_app_id` (appId) and `client[0].api_key[0].current_key` (apiKey).
   No `google-services` Gradle plugin is used. With no `firebase.properties` the launcher still builds and runs,
   and the Cloud sync screen says it is not set up.

### GitHub, Microsoft and Apple sign-in

The sign-in screen always shows **Continue with GitHub / Microsoft / Apple**. They use Firebase's built-in OAuth
providers, which open the provider's page in a browser tab, so there is nothing to add to `firebase.properties`.
A button whose provider is not enabled says so when tapped. Each one needs:

* the provider enabled under **Authentication → Sign-in method → Add new provider**;
* the app's **SHA-1** added in Project settings (the same one as for Google, see step 1);
* the **callback URL** that Firebase shows when you enable the provider, which looks like
  `https://YOUR-PROJECT-ID.firebaseapp.com/__/auth/handler`. You paste it into the provider's developer console.

**GitHub** (free):
1. On GitHub: **Settings → Developer settings → OAuth Apps → New OAuth App**. Any name and homepage URL; set the
   **Authorization callback URL** to Firebase's callback URL.
2. Copy the **Client ID**, then **Generate a new client secret** and copy it.
3. In Firebase, enable **GitHub** and paste both.

**Microsoft** (free; personal and work/school accounts):
1. In the [Azure portal](https://portal.azure.com): **Microsoft Entra ID → App registrations → New registration**.
   For *Supported account types* choose **Accounts in any organizational directory and personal Microsoft
   accounts**. Under *Redirect URI* pick **Web** and paste Firebase's callback URL.
2. Copy the **Application (client) ID** from the overview page.
3. **Certificates & secrets → New client secret**, and copy its **Value** (not the Secret ID). Secrets expire, at
   most after two years; set a reminder to replace it.
4. In Firebase, enable **Microsoft** and paste the client ID and secret.

**Apple** (needs a paid Apple Developer Program membership):
1. At [developer.apple.com](https://developer.apple.com/account/resources/identifiers/list): **Certificates, IDs &
   Profiles → Identifiers**. Register an **App ID** with *Sign in with Apple* enabled (Apple needs one as the
   "primary" ID, even though Harbor is not an iOS app).
2. Register a **Services ID** (for example `io.github.gabiilie95.harbor.signin`). This is the client ID. Enable
   *Sign in with Apple* on it, click **Configure**, choose the App ID from step 1, and add the domain
   `YOUR-PROJECT-ID.firebaseapp.com` and Firebase's callback URL as the return URL.
3. **Keys → +**: create a key with *Sign in with Apple* enabled, linked to the same App ID. Download the `.p8`
   file (it can be downloaded only once) and note the **Key ID**. Your **Team ID** is at the top right of the page.
4. In Firebase, enable **Apple**: enter the Services ID, and under *OAuth code flow configuration* the Team ID,
   Key ID and the contents of the `.p8` file.

Apple gives the user's name only on the first sign-in, and may give a private relay address
(`...@privaterelay.appleid.com`) instead of the real email, if the user chooses to hide it.

**Same email, different sign-in method.** Firebase's default (Authentication → Settings → *User account linking*:
"Link accounts that use the same email") keeps one account per email. If you first signed up with email and password
or Google, and later tap GitHub with the same address, Firebase refuses the new sign-in. Harbor then says the account
already exists and fills in the email. Sign in the way you did before, and Harbor asks **Add GitHub sign-in?**; tap
**Link**, and after that either method opens the same account and groups. **Not now** skips it; you can repeat the
GitHub sign-in later to be asked again.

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
* After that it is automatic. Rename or delete groups, move a device, or remove old devices from the same screen.

## How it behaves

* **What syncs**: the home screen layout (apps, folders, widgets, dock) and launcher settings, using Lawnchair's own
  backup format (layout database, preferences, icon overrides). The wallpaper is not synced.
* **Restoring on a different device** goes through Launcher3's restore path: the layout is re-fitted to that device's
  grid, apps that are not installed appear as "restoring" icons that open their Play Store page, and widgets may need
  to be re-added.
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
  packages on your home screen and your launcher preferences.
* A device that is offline keeps working and catches up the next time it is online.

## What was added

| Path | Purpose |
|---|---|
| `sync-core/` | Pure Kotlin: `SyncDecider`, group rules (`Groups.kt`), chunking/hash/fingerprint, payload metadata. Unit-tested. |
| `lawnchair/src/app/lawnchair/sync/` | `CloudSyncManager` (policy), `CloudStore` (Firestore), `AuthManager` (email, Google, GitHub, Microsoft, Apple, account linking), `CloudBackup` (adapter over `LawnchairBackup`), `LocalFingerprint`, `SyncPrefs`. |
| `lawnchair/src/app/lawnchair/ui/preferences/destinations/CloudSyncPreferences.kt` | The settings screen. |
| `lawnchair/res/values/strings_cloud_sync.xml`, `drawable/ic_cloud_sync.xml` | Strings and icon. |
| `firebase/` | `firestore.rules`, `firebase.json`. |
| `build.gradle`, `settings.gradle`, `gradle/libs.versions.toml` | Firebase dependencies, `harbor` flavor, `firebase.properties` handling, `sync-core` module. |
| `ModelDbController.java` | A change listener, fired on layout writes. |
| `LawnchairApp`, `LawnchairLauncher`, `PreferenceActivity`, navigation/dashboard | Small hooks and the new menu entry. |

## Licensing

Lawnchair's `LICENSE.txt` is Apache-2.0, but 12 source files carry GPL-3 headers. For a private fork you use
yourself that is fine; if you ever distribute builds, the GPL obligations apply to the combined work. Keep
`LICENSE.txt` and Lawnchair's attribution in the tree.
