# Crash reporting (Firebase Crashlytics)

Harbor sends crash reports to Firebase Crashlytics in the same Firebase project as cloud sync. Code:
`launcher/src/com/ilieinc/harborlauncher/crash/CrashReporting.kt`.

## What is sent

- The stack trace of the crash (and ANRs on Android 11+, which Crashlytics reads from the system's exit info).
- Device facts: model, Android version, orientation, free memory and disk, whether the device is rooted.
- Harbor's version, plus three custom keys: `channel`, `build_type` and `commit`.
- Crashlytics' random installation UUID and the Firebase installation ID. Neither is tied to the user's account.

## What is never sent

- No user ID (`setUserId` is never called), email, Google account, sync group, device name, apps or layout.
- No log breadcrumbs (`Crashlytics.log` is never called) and no Analytics events: Harbor has no Analytics SDK.
- No advertising ID: the manifest removes the `AD_ID` permission and turns Analytics, ad ID and SSAID
  collection off in case a library ever pulls Analytics in.

Exception messages are sent as they are. Keep personal data out of exception messages Harbor throws.

## The switch

Settings → About → Privacy → **Send crash reports**, on by default and shown only in builds with Firebase
configured. Collection is off in the manifest and switched on in `HarborApp.onCreate` from that setting, so turning
it off takes effect for the next crash and deletes reports that were not sent yet.

## Build notes

- Crashlytics needs a build ID resource that its Gradle plugin normally injects, and that plugin requires the
  google-services plugin, which Harbor does not use. `build.gradle` sets `com.crashlytics.android.build_id` from the
  commit instead.
- No mapping files are uploaded. Release builds use `-dontobfuscate` (proguard.pro), so traces are readable in
  Crashlytics and Play vitals. R8 still shrinks and optimizes.
- Firebase console: open **Crashlytics** in the harbor-launcher project once; reports show up after the first crash
  from a build with this code (they are sent on the next app start after the crash).

## Play data safety answers for crash reporting

| Data type | Collected | Shared | Optional | Purpose |
|---|---|---|---|---|
| App info and performance → Crash logs | Yes | No | Yes (setting) | Analytics (fixing crashes) |
| App info and performance → Diagnostics | Yes | No | Yes (setting) | Analytics (fixing crashes) |
| Device or other IDs | Yes (Crashlytics installation UUID, Firebase installation ID) | No | Yes (setting) | Analytics |

Data is encrypted in transit. Google processes it as Harbor's service provider, which Play does not count as
sharing. Crashlytics keeps crash data for 90 days.
