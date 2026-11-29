# Harbor launcher: project notes

Handoff notes for continuing this project in a new Claude project or session. Everything here was true on
2026-11-28. Where something is unverified, it says so.

## 1. What we are building

An Android launcher for personal use on the owner's own devices (private repo):

- **Looks and feels like Pixel Launcher**, with improvements on top.
- **Cross-device sync through a Firebase account**: sign in on a new device and your home screen layout and
  launcher settings follow you ("seamless device switching").
- **Sync groups**: the user defines groups such as "Work phone" or "Tablet". **Each device belongs to exactly one
  group**, and every group has its own synced layout.
- **Firebase with social login, and backups**: sign in with Google (done) and other social providers (to do), and
  keep restorable cloud backups, not just the live sync copy (to do).
- Requested scope, in the owner's words: "all Pixel Launcher functionality plus cross device sync".

| | |
|---|---|
| Name | **Harbor** (the earlier working name was Pebble, so the repo is still called Pebble-Launcher) |
| Repo | `github.com/gabiilie95/Pebble-Launcher` (private), branch `main` |
| Application ID | `com.ilieinc.harborlauncher` (debug builds: `com.ilieinc.harborlauncher.debug`) |
| Base | Lawnchair `16-dev` at upstream commit `fc100ae9095a83b8b51c447a3b0a4ce2b399ad59` |

## 2. Decisions and why

1. **No decompiling or cloning Pixel Launcher.** The owner offered an APK. It was declined: it is proprietary Google
   code, an R8-obfuscated APK does not rebuild into maintainable source, and its gesture navigation, Recents and
   Google integrations depend on system privileges and Google signatures a repackaged app does not get.
2. **Base = Lawnchair 16-dev.** Lawnchair is a Launcher3 + Quickstep fork (Launcher3 is the open-source code Pixel
   Launcher is built on) with a working Gradle build and many Pixel-style features already in place.
   Alternatives considered and dropped:
   - plain AOSP Launcher3, which needs a full AOSP tree to build;
   - a from-scratch Jetpack Compose launcher. A prototype layout engine was built and tested, then abandoned
     because it could never feel identical to Pixel Launcher. It is not in the repo.
3. **Licensing.** Lawnchair's `LICENSE.txt` is Apache-2.0, but 12 source files carry GPL-3 headers. That is fine for
   private use. Distributing builds would bring in GPL obligations. Keep `LICENSE.txt` and Lawnchair's attribution.
4. **Sync payload = Lawnchair's own backup zip** (`HarborBackup`):
   - `launcher.db` (the layout), the launcher preference files, and the Room DB named `preferences` (icon and
     folder overrides). The wallpaper is not included.
   - Restoring goes through Launcher3's `RestoreDbTask`, so the layout is re-fitted to the target device's grid,
     apps that are not installed become "restoring" icons that open the Play Store, and widgets may need re-adding.
5. **Firestore, not Cloud Storage**, for the payload: Storage needs the paid Blaze plan for new projects. Payloads
   are split into ≤700 KB chunk documents to stay under Firestore's 1 MiB document limit.
6. **Firebase configured without the google-services Gradle plugin.**
   - Values come from an untracked `firebase.properties` (template: `firebase.properties.example`) or
     `HARBOR_FIREBASE_*` environment variables, are baked into `BuildConfig`, and are used for
     `FirebaseApp.initializeApp`.
   - Why: it avoids the plugin's compatibility risk with AGP 9, and the app still builds and runs with no config
     (the sync screen then says "not set up").
7. **Conflict model: whole-payload, last writer wins**, with revision numbers.
   - The push decision is re-made inside a Firestore transaction, so a racing push from another device is caught.
   - The first sync of a device that already has a layout always asks the user before overwriting either side.
   - A layout overwritten by a conflict is kept locally as a "restore previous layout" backup.
8. **Git history.**
   - The upstream tree was imported as one snapshot root commit, because the original shallow clone could not be
     pushed to an empty repo.
   - Remote `upstream` points at Lawnchair. Fork changes sit as separate commits on top (see §8, updating upstream).

## 3. Repository map (what the fork added)

| Path | What it is |
|---|---|
| `sync-core/` | Pure-Kotlin JVM module, unit-tested. `SyncDecider` (push/pull/ask decisions), `Groups.kt` (group and device rules), `Chunker` and `Fingerprint` (chunking, SHA-256, change fingerprints), `PayloadMeta` (metadata plus version gating). |
| `launcher/src/com/ilieinc/harborlauncher/sync/` | Android side. `CloudSyncManager` (policy and orchestration, singleton via `MainThreadInitializedObject`), `CloudStore` (Firestore I/O), `AuthManager` (email/password and Google via Credential Manager), `CloudBackup` (adapter over `HarborBackup`), `LocalFingerprint`, `SyncPrefs` (device-local bookkeeping), `FirebaseConfig`, `TaskExt` (`Task.await()`). |
| `launcher/src/com/ilieinc/harborlauncher/ui/preferences/destinations/CloudSyncPreferences.kt` | Settings → Cloud sync screen: sign-in, status, this device, groups, other devices, danger zone, first-sync choice dialog. |
| `launcher/res/values/strings_cloud_sync.xml`, `launcher/res/drawable/ic_cloud_sync.xml` | Strings and icon, kept in their own files so upstream merges stay clean. |
| `firebase/firestore.rules`, `firebase/firebase.json` | Security rules. |
| `sync-core/.../layoutimport/core/`, `launcher/src/com/ilieinc/harborlauncher/layoutimport/`, `LayoutImportPreferences.kt` | Import a home screen from screenshots or screen recordings (on-device OCR, icon matching, preview, apply). See `LAYOUT_IMPORT.md`. |
| `harbor-feed/`, `launcher/src/com/ilieinc/harborlauncher/HarborFeed.kt` | Harbor Feed, the companion app release builds use to show the Google feed (Lawnfeed only serves Lawnchair). `FeedBridge` trusts it when it has the same signing key. See `FEED.md`. |
| `claude-project/` | These notes, `HARBOR_SYNC.md` (the user-facing setup and behaviour guide) and `PROJECT_INSTRUCTIONS.md`. |
| Small upstream edits | See the list below. |

Small edits to upstream files:

- `build.gradle`: `harbor` flavor and application ID, app label "Harbor", APK name, Firebase `BuildConfig` fields,
  dependencies, licensee allowance.
- `settings.gradle`: `include ':sync-core'`.
- `gradle/libs.versions.toml`: Firebase, Credential Manager, Google ID, and the `kotlin-jvm` plugin.
- `ModelDbController.java`: a static change listener fired on favorites-table writes, marked `[Harbor]`.
- `HarborApp.kt`: starts the sync manager.
- `HarborLauncher.kt`: `finishBindingItems` calls `onWorkspaceBound`.
- `PreferenceActivity.kt`: `onStop` calls `onSettingsChanged`.
- Navigation route, graph entry and dashboard entry for the new screen.
- Branding (2026-11-28): `harbor/res` holds the Harbor icons (sailboat adaptive icon, settings icon) and config
  overrides; `harbor/branding.gradle` generates "Lawnchair" -> "Harbor" overrides of every upstream string in every
  locale at build time (into `build/generated/harbor/brand-res`). Both are res dirs of the `lawnWithQuickstepHarbor`
  source set, which outranks the upstream ones, so no upstream string or icon file is edited. The About screen
  (`About.kt`, `AboutViewModel.kt`) links to Harbor's repo and credits Lawnchair; links live in `HarborLinks.kt`.

## 4. How sync works

**Firestore layout** (everything under the signed-in user; the rules allow only the owner):

```
users/{uid}/groups/{groupId}                          name, createdAtMs
users/{uid}/devices/{deviceId}                        name, groupId (the ONE group), lastSeenMs, model,
                                                      formFactor (phone/foldable/tablet; optional)
users/{uid}/groups/{groupId}/state/current            PayloadMeta: revision, updatedAtMs, deviceId, deviceName,
                                                      schema, appVersion, size, sha256, chunks
users/{uid}/groups/{groupId}/state/current/chunks/{n} i, revision, data (Blob)
users/{uid}/backups/{backupId}                        BackupMeta: name, kind, createdAtMs, deviceId, deviceName,
                                                      groupId, groupName, schema, appVersion, size, sha256, chunks
users/{uid}/backups/{backupId}/chunks/{n}             i, data (Blob)
```

**Cloud backups (restore points)** (`BackupStore`, `Backups.kt` in sync-core, `CloudBackupSection.kt`):
- A backup is the same `CloudBackup.export` zip, written once in one batch (metadata plus up to 8 chunks, about
  5.6 MB) and never updated; the rules allow create, read and delete only.
- Kinds: `manual`, `before_pull` (a pull with `conflict = true` is about to discard local edits) and
  `before_restore`. Automatic ones are best effort with a 20-second cap, so they never block the pull or restore.
- The newest 10 are kept (`BackupRules.toPrune`): automatic ones are pruned first, the one just made never is.
- Restore downloads and hash-checks the chunks, applies through `CloudBackup.apply`, sets the `FORCE_DIRTY`
  fingerprint (so the next sync pushes it as the group's layout) and restarts, like "restore previous layout".
- "Delete my cloud data" deletes the backups too.

**Groups.**
- Group membership is stored only as the single `groupId` field on each device record, so a device can never be in
  two groups.
- The rules use `existsAfter()`, so a device can only point at a group that exists once its batch is applied.
- Limits: at most 10 groups; names of 1 to 40 characters, unique ignoring case and spacing.
- Deleting a group unassigns its devices.
- A device can remove other devices, but not itself (it signs out instead).
- Form factors (`FormFactor.kt`, `GroupAdvice`): detected from Launcher3's `InvariantDeviceProfile.deviceType`.
  Used to suggest group names, recommend a group and warn before joining a group of another kind (mixing is allowed;
  Gabriel chose "suggest and warn" on 2026-11-29). If the published rules predate the field, `CloudStore.persist`
  retries without it.
- The status card on the Cloud sync screen comes from `SyncStatus.of` (sync-core, tested).
- First-run setup: `onboarding/HarborSetup.kt` (shown once, full screen) and `HarborSetupScreen.kt`. It replaced the
  launcher's call to `LayoutImportOnboarding.maybeShow`; installs that saw that older offer count as set up.
- Changing group resets the local sync bookkeeping (`forGroupChange`), so the next sync asks "use the group's
  layout or keep this device's".

**Decision table** (`SyncDecider`, tested):

| Situation | Decision |
|---|---|
| No cloud copy | Push, unless this is a pristine install that has never synced. |
| Cloud copy present, never synced here | Pull if pristine, otherwise ask. In practice the app always passes "not pristine", so it always asks. |
| Same revision | Push if there are local edits, otherwise nothing. |
| Newer cloud revision, no local edits | Pull. |
| Newer cloud revision with local edits | The most recent edit wins. If the cloud wins, the local layout is kept as a conflict backup. |
| Echo of our own write | Adopt its revision. |
| Cloud revision older than ours (cloud was reset) | Push if there are local edits, else pull. |

**When things happen** (`CloudSyncManager`):
- **Local edits** are pushed 8 seconds after they stop, and again when the app goes to the background (2 seconds
  after the last activity stops).
- **Incoming layouts** are applied immediately only within 10 seconds of the launcher coming to the foreground (and
  only without a conflict), otherwise when the user leaves the launcher, or right away on "Sync now".
- **Applying a pulled layout restarts the launcher process.** `HarborBackup.restore` replaces the databases
  directory underneath the running app, so the restart is unavoidable.
- **After a restore**, the baseline fingerprint is captured 2 seconds after the workspace finishes binding, so that
  restore-time grid migration does not look like a user edit.
- **Live updates:** while the app is in the foreground, a snapshot listener on the group's `state/current` triggers
  a sync.

**What counts as a local edit**:
- `ModelDbController` writes trigger a check, but the real test is a fingerprint over:
  - canonical favorites rows, leaving out the modified time, restored flags, widget IDs and icon blobs;
  - the backed-up launcher preferences, sorted;
  - the DataStore file;
  - the Room DB.
- The Room DB is checkpointed (`PRAGMA wal_checkpoint(FULL)`) before it is hashed or copied.

**Device-local state** (`SyncPrefs`, preference file `harbor_cloud_sync`, untouched by restores):
- the random device ID;
- the enabled flag;
- the cached group ID;
- the base revision, fingerprint and settle flag;
- the conflict-backup time.

The conflict backup itself is the file `filesDir/harbor-sync/conflict-backup.zip`.

**Auth** (`AuthManager`):
- email/password: sign in, create account, reset password;
- Google sign-in via Credential Manager. This needs `webClientId` in `firebase.properties` and the signing key's
  SHA-1 registered in Firebase.

## 5. Building

- **Toolchain:** JDK 21. Gradle wrapper 9.8.1, AGP 9.4.1, Kotlin 2.4.21 (all pinned by Lawnchair).
- **SDK:** `platforms;android-37.2` and `build-tools;37.0.0`; minSdk is 26.
- **Variant:** flavor dimensions are app (`lawn`), recents (`withQuickstep`) and channel (`harbor` is the default;
  `github`, `nightly` and `play` remain from upstream).

```
git submodule update --init --depth 1        # platform_frameworks_libs_systemui (16-dev, 24bfa2e)
./gradlew assembleLawnWithQuickstepHarborDebug
```

The pure logic tests are in `sync-core/src/test`; run them with `./gradlew :sync-core:test`.

**Android SDK on a Linux container:** run `bash claude-project/setup-android-sdk.sh`. It installs the command-line
tools, `platforms;android-37.2`, `build-tools;37.0.0` and `platform-tools` into `/root/android-sdk` (or
`$ANDROID_HOME`), initialises the submodule, writes the git-ignored `local.properties`, and adds the Maven Central
mirror below. It is safe to run again. The `pebble-launcher` cloud environment runs it as its setup script.

**Cloud sessions (Claude Code on the web).**
- Use the personal environment **`pebble-launcher`**. It allows `dl.google.com` (Google Maven and the SDK) and
  `jitpack.io` (Lawnchair's `RestrictionBypass` and `libsu`), plus the default package registries.
- **Maven Central answers 429 to the shared egress almost every time**, and Gradle then disables the repository for
  the rest of the build, so retrying does not converge. The fix is Google's mirror of Maven Central,
  `maven-central.storage-download.googleapis.com`, which the setup script puts first through the user-level init
  script `~/.gradle/init.d/maven-central-mirror.gradle`. Nothing in the repository refers to it, so GitHub CI and
  local builds are unaffected.
- With the mirror, a cold `assembleLawnWithQuickstepHarborDebug` takes about 9 minutes on 4 cores; an incremental
  one takes seconds.
- **CI is a second way to build:** GitHub Actions builds the APKs on every PR (`ci.yml`) and on every push to `dev`
  (`harbor.yml`).

## 6. Status on 2026-11-28 (first compile)

**Verified:**
- **The Android app compiles and the APKs build** in a cloud container: `assembleLawnWithQuickstepHarborDebug`,
  `assembleLawnWithQuickstepHarborRelease` (R8), and CI's variants `GithubDebug`, `PlayDebug` and `NightlyRelease`.
  The Kotlin sync code compiled on the first try, with only warnings (redundant `Unit` in `AuthManager`, deprecated
  `LauncherAppState` in `CloudBackup` and `LocalFingerprint`).
- `sync-core`'s unit tests pass (49 for sync, 66 with the backup tests merged from `dev`). They cover the decisions, the group rules (including a 2,000-step randomized
  check that a device is never in two groups), chunking, hashing, fingerprints and metadata.
- `./gradlew spotlessCheck` passes (CI's check-style job).
- `dev` with the cloud backups (PR #2) and Pixel parity (PR #3) work merged also compiles. It needed one fix:
  `PermissionRequestActivity` passed `getStringArrayExtra`'s `Array<out String?>` where `Array<String>` is expected.

**What the first build needed (all in build files, no sync code changes):**
- `checkDuplicateClasses` failed: Firestore 26's `protolite-well-known-types` 18.0.1 bundles
  `com.google.protobuf.DescriptorProtos`, which Lawnchair's `protobuf-javalite` 4.36.2 also has. Firebase BOM
  35.2.0 (Firestore 27.2.0) uses `protolite-well-known-types` 19.0.0, which no longer bundles it, so the BOM was
  bumped. Excluding the protolite module instead would have removed `com.google.rpc`/`com.google.type` classes
  Firestore needs at runtime.
- The `licensee` check rejected four license URLs of new transitive dependencies (Play core-common, Play Integrity,
  animal-sniffer-annotations, re2j); they are now allowed in `build.gradle`.
- ktlint formatting of the sync files and `HarborLauncher.kt` imports (`spotlessApply`).

**Not verified yet:**
- Running on a device: sign-in, push, pull, the group flows and restore.
- `firestore.rules` (no emulator run).
- The Google sign-in configuration.

**Releases:** `.github/workflows/harbor.yml` publishes APKs to GitHub Releases. Each push to `dev` replaces the
`dev-latest` pre-release with a debug APK; each `v*` tag builds the release APK into a release for that tag (a
suffixed tag such as `v0.1.0-rc1` is a pre-release). Without the `HARBOR_KEYSTORE*` secrets each run signs with a
throwaway key, so APKs from different runs will not install over each other. The `HARBOR_FIREBASE_*` secrets fill in
`firebase.properties`; without them cloud sync is off in CI builds.

**App updates** (`launcher/src/com/ilieinc/harborlauncher/update/`, Settings → App updates):
- Harbor reads the public GitHub Releases of `BuildConfig.HARBOR_UPDATE_REPO` (default `gabiilie95/Pebble-Launcher`,
  made public on 2026-11-28 for this). No token is used.
- Debug builds follow `dev-latest` (matched by commit and CI run number); release builds follow `v*` tags, compared
  with `BuildConfig.HARBOR_RELEASE_TAG`, which `harbor.yml` sets. Release candidates are offered unless the user turns
  them off. The choice logic is `UpdatePicker` in `sync-core` (unit-tested).
- A JobScheduler job checks every 6 hours. On an unmetered network it downloads the APK straight away and posts
  "ready to install"; otherwise it posts "available" with a Download button. Tapping install goes through
  `UpdateInstallActivity`, which asks for "install unknown apps" when needed, then opens the system installer.
- The download is checked against GitHub's SHA-256 digest, the package name and the installed signing key. A key
  mismatch (any two CI runs without `HARBOR_KEYSTORE`) is reported instead of letting the installer fail.
- The components are declared in `harbor/AndroidManifest.xml`, so only the `harbor` flavor schedules the job.

**Branches:** PRs target `dev`; releases are cut from `dev`.

**Commits:**
- `99ad8e2` import Lawnchair 16-dev
- `1f8498d` cloud sync with groups
- `a13006f` rename to Harbor
- `6f11651` sync-core build fix

## 7. Next steps (in order)

1. ~~**First compile.**~~ Done on 2026-11-28 (see §6).
2. **Firebase project.**
   - Create the project and an Android app for `com.ilieinc.harborlauncher` (and `.debug`), with the SHA-1.
   - Enable Email/Password and Google sign-in.
   - Create Firestore and publish `firebase/firestore.rules`.
   - Fill in `firebase.properties`.
3. **Device test pass:**
   - sign in on two devices and create a group;
   - join the group on the second device and check both choices of the first-sync dialog;
   - edit on A and watch it appear on B (on leaving the launcher, or with "Sync now");
   - force a conflict and check that "restore previous layout" works;
   - move a device between groups, delete a group, remove a device;
   - check behaviour offline;
   - on a device with a different grid size, check that the layout re-fits and missing apps become Play Store icons.
4. **Cloud backups (restore points)**: implemented and merged into `dev` (see §4). Compiles, and its sync-core tests
   pass; not yet run on a device. The original design was:
   - Reuse `CloudBackup.export` plus `Chunker` and `PayloadMeta`.
   - Store them at `users/{uid}/backups/{backupId}` (metadata: name, createdAtMs, deviceName, groupId, size, sha256,
     chunks), with chunks under `.../chunks/{n}`.
   - In the UI: "Back up now" (with an optional name), a list of backups showing device and date, Restore (which
     goes through the same apply-and-restart path, then marks the result dirty so it becomes the group's layout),
     and Delete.
   - Keep the last N backups (for example 10), plus an optional automatic backup before every pull that discards
     local edits. Extend the rules to match.
5. **More social logins.**
   - GitHub, Microsoft and Apple through Firebase's built-in OAuth providers:
     `OAuthProvider.newBuilder("github.com" / "microsoft.com" / "apple.com")` with
     `FirebaseAuth.startActivityForSignInWithProvider(activity, provider)`. These need no extra SDK, only the
     provider enabled in the console.
   - Handle `ERROR_ACCOUNT_EXISTS_WITH_DIFFERENT_CREDENTIAL` by offering to link accounts.
   - Facebook would need the Facebook SDK and a Facebook app, so leave it out unless asked.
6. **Pixel feature parity, a gap analysis.** Done: see `PIXEL_PARITY.md` next to this file for what is present,
   what is missing (and the PR for each) and the hard limits.
   - Check against Lawnchair's docs what Lawnchair already gives: the Pixel-style home screen and app drawer,
     themed icons, Material You colours, a Smartspace / At a Glance replacement, search, gestures, icon packs.
   - Then list what is missing.
   - Known hard limit: the Pixel's system gesture navigation and Recents (Quickstep) only work for the
     system-designated Recents provider, which a normal app install is not. Lawnchair documents its workarounds.
   - Google's own At a Glance and Discover feed are proprietary.
7. **Optional.**
   - Rename the GitHub repo to Harbor (then `git remote set-url origin ...`).
   - Add tests for the Firestore rules with the Firebase emulator.
   - Add instrumentation tests for the sync manager.

## 8. Gotchas

- Lawnchair has an unrelated **"pebble" icon shape** (`IconShape.Pebble`, `icon_shape_pebble` strings). Never rename
  it as part of naming work.
- `HarborBackup.restore` deletes the whole app `databases` directory before extracting, which is why applying a
  pull always restarts the process.
- The `ModelDbController` listener also fires on the loader's own writes during startup. That is why dirtiness is
  decided by the fingerprint, not by the event.
- The `play` flavor turns off file-access features (`isPlayStoreFlavor()`). `harbor` behaves like `github`.
- `CloudSyncManager` uses its own `Application.ActivityLifecycleCallbacks` counter for foreground/background, with a
  2-second delay to ride out rotations.
- **Updating from upstream:** history was imported as a snapshot, so take a newer Lawnchair snapshot, import it the
  same way, then run `python3 harbor/rename/rename_from_lawnchair.py` and `./gradlew spotlessApply` on it so it uses
  Harbor's names, and re-apply the fork commits on top (`git format-patch`, then `git am`). Since the 2026-11-28
  rename (package and app ID `com.ilieinc.harborlauncher`, `Lawnchair*` classes renamed `Harbor*`, source root
  `launcher/`), the fork commits only apply cleanly to a renamed snapshot. Fork changes are kept in new files on
  purpose, so this stays manageable.
- **Names the rename keeps:** the bare word "Lawnchair" (copyright headers, credits, string text, which
  `harbor/branding.gradle` rebrands at build time), the submodule's `app.lawnchair.icons.*` classes, the icon pack
  intents `app.lawnchair.icons.THEMED_ICON` and `app.lawnchair.APPLY_ICONS`, the Lawnicons and Lawnfeed package
  names, and stored preference keys.
- Dependency versions in `libs.versions.toml` were pinned from memory. They resolved, but bump them freely.

## 9. Claude project instructions

The text to paste into the project's custom instructions is in `PROJECT_INSTRUCTIONS.md`, next to
this file.
