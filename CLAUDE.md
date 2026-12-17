# Harbor (fork of Lawnchair 16-dev)

Harbor is a personal Pixel-style Android launcher: Lawnchair (Launcher3-based) plus Firebase cloud sync with sync
groups. **Full context, decisions, status and next steps: `claude-project/PROJECT_NOTES.md`.** User-facing setup:
`claude-project/HARBOR_SYNC.md`.

## Where the fork's code is

- `sync-core/`: pure Kotlin (sync decisions, group rules, chunking, fingerprints), with unit tests. Put new pure
  logic here.
- `launcher/src/com/ilieinc/harborlauncher/sync/`: Android sync code (`CloudSyncManager`, `CloudStore`, `AuthManager`,
  `CloudBackup`, ...).
- `launcher/src/com/ilieinc/harborlauncher/ui/preferences/destinations/CloudSyncPreferences.kt`: the Cloud sync settings screen.
- `tv/`: Harbor for TV, a Compose for TV launcher on the same account and groups (see `claude-project/HARBOR_TV.md`).
  Its pure logic (TV state, merge, phone look) is in sync-core `com.ilieinc.harborlauncher.tv.core`.
- `firebase/firestore.rules`: security rules. Update them together with any change to the Firestore layout.

## Build and test

```
bash claude-project/setup-android-sdk.sh     # SDK, submodule, local.properties, Maven Central mirror
./gradlew :sync-core:test
./gradlew assembleLawnWithQuickstepHarborDebug
./gradlew :tv:assembleDebug                  # Harbor for TV
```

- Needs JDK 21 and the Android SDK packages `platforms;android-37.2` and `build-tools;37.0.0` (install commands are
  in `claude-project/PROJECT_NOTES.md` §5).
- Cloud sessions need the `pebble-launcher` environment (it allows `dl.google.com` and `jitpack.io`).
- Maven Central rate-limits cloud sessions (429). The setup script adds a user-level Gradle init script that resolves
  from Google's Maven Central mirror first; without it the build does not get through dependency resolution.
- PRs target the `dev` branch; releases are cut from `dev` (see `.github/workflows/harbor.yml`).

## Conventions

- Keep fork changes in new files where possible, so upstream Lawnchair updates stay easy to re-apply.
- Mark any edit to an upstream file with a `[Harbor]` comment.
- New strings go in `launcher/res/values/strings_cloud_sync.xml` (or another new `strings_*.xml`), not in upstream
  `strings.xml`.
- Lawnchair's `IconShape.Pebble` / `icon_shape_pebble` is an unrelated icon shape. Do not rename it.
- Never decompile or copy proprietary code (Pixel Launcher included).
- Report honestly what was compiled, tested or run on a device. The Android code compiles; it has not been run on a
  device yet (see `claude-project/PROJECT_NOTES.md` §6).
