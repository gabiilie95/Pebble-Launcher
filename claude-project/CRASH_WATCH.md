# Crash watch: crashes reported automatically, then fixed by a daily Claude run

## 1. Reporting (in the app)

Harbor sends crashes to Firebase Crashlytics on its own (CRASH_REPORTING.md): on by default, no personal data,
switch in Settings › About › Privacy. A fatal crash is saved on the phone when it happens and uploaded the next
time Harbor starts, which for a launcher is usually seconds later. Crashlytics starts first in `HarborApp.onCreate`,
before the rest of the launcher, so crashes during startup are caught as well.

- When Harbor enters crash-loop safe mode, it also records a non-fatal `CrashLoopException`, so loops stand out.
- Errors Harbor recovers from (sync scopes, the Firestore guard) are recorded as non-fatals.
- The crash screen says the crash is sent automatically when reporting is on.

One gap remains: if the phone switches to another Home app and Harbor never starts again, the last report is not
uploaded until it does.

## 2. Reading crashes from a cloud session

`claude-project/crash-check.sh [days] [out-dir]` uses the Firebase CLI to save, for every Android app of the
`harbor-launcher` project, the top Crashlytics issues of the last days and the latest event (stack trace, device,
version) of each. It reads the service account key from the environment variable `HARBOR_CRASHLYTICS_KEY`.

One-time setup (Gabriel):

1. Google Cloud console, project `harbor-launcher`: APIs & Services › enable **Firebase Crashlytics API**.
2. IAM & Admin › Service accounts › Create service account `harbor-crash-reader`, role **Firebase Crashlytics
   Viewer** (read-only). Keys › Add key › JSON.
3. Claude project settings › Cloud environment › gear beside `pebble-launcher` › add an environment variable
   `HARBOR_CRASHLYTICS_KEY` whose value is the whole JSON key. Delete the downloaded file afterwards.

Crash data stays out of the repo and its issues, because the repo is public.

## 3. The daily crash check

A scheduled Claude run in the `pebble-launcher` environment:

1. Runs `crash-check.sh 7`.
2. Skips issues already handled: open or merged PRs whose body has `Crashlytics issue: <id>`.
3. For each new issue, worst first (crash loops, then fatal crashes by user count, then non-fatals): finds the cause
   from the stack trace, fixes it on a branch from `dev`, builds, and opens a PR to `dev` with `Crashlytics issue: <id>`,
   the version and the stack trace summary (no device details). It merges into dev once the build passes, as for any
   thread.
4. Reports in the project chat only when it opened a fix or found a crash it could not fix.
