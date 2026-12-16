# Harbor 1.0 on Google Play: release checklist

Prepared on 2026-11-30. What the code already does, what Gabriel does in the Play Console (in order), and the
answers to paste into Play's forms.

## 1. What the repository does for Play

| Item | Where |
|---|---|
| `play` channel flavor: same app ID `com.ilieinc.harborlauncher`, same signing key as GitHub builds | `build.gradle` |
| Play build drops all-files access, media/storage permissions, `REQUEST_INSTALL_PACKAGES` and `FOREGROUND_SERVICE_DATA_SYNC` | `play/play.gradle` (edits the merged manifest) |
| No self-updater on Play (no App updates page, no update job, no Harbor Feed download). The feed status row says swipe right opens the Google app and links to the README's feed section (no in-app download) | `HarborApp.kt`, `PreferencesDashboard.kt`, `HomeScreenPreferences.kt` |
| File search and reading the current wallpaper are off on Play (`isPlayStoreFlavor()`); layout import uses the photo picker | upstream Lawnchair code |
| Version 1.0.0; versionCode from the tag (see `build.gradle`, "Versioning") | `build.gradle` |
| The app bundle `Harbor-<tag>-play.aab` is attached to every `v*` release; CI builds it on every PR | `.github/workflows/harbor.yml`, `ci.yml` |
| Delete my account (cloud data and the Firebase account) in Settings → Cloud sync | `CloudSyncManager.deleteAccount` |
| Privacy policy, linked from Settings → About | `PRIVACY.md`, `HarborLinks.PRIVACY_POLICY` |
| Listing texts, 512 px icon, feature graphic, screenshot framer | `play/listing/` |

Play's target API requirement is met (targetSdk 37). Crash reporting is Firebase Crashlytics only (no Analytics,
no AD_ID), with an opt-out in Settings → About; details in `CRASH_REPORTING.md`. Play's Android vitals also show
crashes.

## 2. Gabriel's steps in the Play Console

1. **Developer account.** A personal account created after November 2023 must run a **closed test with at least
   12 testers for 14 days in a row** before it can apply for production. Plan for that: it is the longest step.
   An organization account (needs a D-U-N-S number) skips it.
2. **Create the app:** name "Harbor Launcher", default language English (US), App, Free.
3. **Play App Signing with the existing Harbor key** (chosen 2026-11-30):
   - Setup → App signing → "Use a different key" → "Export and upload a key from Java keystore".
   - Download Play's PEPK tool and encryption key there, then run it on the keystore behind the `HARBOR_KEYSTORE`
     secret. It writes an encrypted zip; upload it. The key must be RSA 2048 bits or more.
   - Upload key: the same key is fine to start. To separate them later, create a new upload key and ask for an
     upload key reset in the same page. If the upload key is ever lost, Google can reset it; the app key is safe
     with Google.
   - **As it turned out (2026-12-10), Play signs with its own app signing key**, not Harbor's. Its SHA-1 and SHA-256
     (Play Console → Test and release → App integrity → App signing key certificate) must be in the Firebase Android
     app, or Google sign-in fails. They were added on 2026-12-10. The Play SHA-256s are also trusted by Harbor Feed
     (`HarborKeys.kt` / `HarborSigningKeys.kt`). Play and GitHub installs can't update over each other.
4. **Cut the release candidate:** Actions → Harbor APK → Run workflow on `dev` with `release_tag` `v1.0.0-rc1`.
   The release gets `Harbor-v1.0.0-rc1-play.aab`.
5. **Internal testing:** upload that `.aab`, add yourself as a tester, install from Play, check sign-in, sync and the
   home screen. Note: a Play install replaces a GitHub install only when the keys match (they do).
6. **App content** (Policy → App content), answers in §3 to §6.
7. **Store listing** (Grow → Store presence → Main store listing), texts and images in `play/listing/` (§7).
8. **Closed test** with 12+ testers for 14 days (personal accounts), then **apply for production**.
9. **Production:** after the dev→main release PR is merged, tag `v1.0.0`, upload `Harbor-v1.0.0-play.aab`, roll out.
   After the release, set `harborVersion` in `build.gradle` to the next version.

Before step 6 the privacy policy must be online. `HarborLinks.PRIVACY_POLICY` points at `PRIVACY.md` on `main`, so it
goes live when the release PR (dev→main) is merged. Until then, use the `dev` URL in the console:
`https://github.com/gabiilie95/Pebble-Launcher/blob/dev/PRIVACY.md`.

## 3. App content answers

- **Privacy policy:** `https://github.com/gabiilie95/Pebble-Launcher/blob/main/PRIVACY.md`
- **App access:** "All functionality is available without special access." Sign-in is optional and only needed for
  cloud sync; reviewers can create an account in the app with any email. (If Play asks for credentials, give a
  test email/password account.)
- **Ads:** No.
- **Content rating:** category "All other app types"; no violence, sexuality, language, drugs, gambling or user
  content sharing between users; "users can interact or exchange content": No; "shares location with other users":
  No; web browsing: the app opens web searches in the browser only. Expected rating: Everyone / PEGI 3.
- **Target audience:** 13 and over (18+ is simplest). Not designed for children.
- **News app:** No. **COVID-19, government, financial, health:** No.
- **Data safety:** §4.
- **Account deletion URL:** `https://github.com/gabiilie95/Pebble-Launcher/blob/main/PRIVACY.md#deleting-your-account-and-data`
- **Advertising ID:** the app does not use it. If Play flags the `AD_ID` permission from a library, add it to the list in
  `play/play.gradle` and answer No.

## 4. Data safety form

General questions:
- Does the app collect or share any of the required user data types? **Yes**
- Is all user data encrypted in transit? **Yes**
- Do you provide a way for users to request that their data be deleted? **Yes** (in app and by email)

Data types (all **collected, not shared**; processing by Google Firebase (including Crashlytics) and Open-Meteo is on Harbor's behalf, which
Play does not count as sharing; search queries go to the user's chosen provider at their request):

| Category → type | Collected | Optional? | Purpose | Ephemeral |
|---|---|---|---|---|
| Personal info → Email address | Yes | Optional (only for sync) | App functionality, Account management | No |
| Personal info → Name | Yes (Google sign-in display name) | Optional | Account management | No |
| Personal info → User IDs | Yes (Firebase account ID) | Optional | App functionality, Account management | No |
| Location → Approximate location | Yes (weather) | Optional | App functionality | No |
| Photos and videos → Photos | Yes (synced wallpapers; screenshots for the cloud Gemini check) | Optional | App functionality | No (wallpapers); Yes (screenshots) |
| App activity → Other user-generated content | Yes (home screen layout, folders, icon edits, backups) | Optional | App functionality | No |
| App activity → In-app search history | Yes (web suggestions query sent to the search provider) | Optional | App functionality | Yes |
| App info and performance → Crash logs | Yes (Crashlytics) | Optional (switch in About) | Analytics | No |
| App info and performance → Diagnostics | Yes (device model, Android version, free RAM/disk) | Optional | Analytics | No |
| Device or other IDs | Yes (random Harbor device ID, device name and model; Crashlytics and Firebase installation IDs) | Optional | App functionality, Analytics | No |
| Financial info → Purchase history | Yes (optional tips, processed by Google Play Billing) | Optional | App functionality | No |
| Apps on device → Installed apps | Yes (apps placed on the synced home screen) | Optional | App functionality | No |

Not collected: contacts, calendar, usage stats, notifications and accessibility data (read and used on the device
only), financial info, health, messages, audio, files, web history, advertising ID.

## 5. Permission declarations

**QUERY_ALL_PACKAGES** (Policy → App content → Sensitive permissions). Core purpose: **Device search / launcher**.
Paste:

> Harbor is a home screen replacement (launcher). Its core function is to show every app installed on the device on
> the home screen and in the app drawer, let the user launch them, and search them. This requires seeing all
> installed packages, including ones without a launcher activity used for widgets and shortcuts. The app list is
> used on the device; when the user turns on cloud sync, only the apps they placed on their home screen are stored
> in their private account.

**Accessibility API** (Sensitive app permissions → Accessibility API). `isAccessibilityTool` is deliberately unset:
Harbor is not an accessibility tool, so it relies on the in-app prominent disclosure
(`gestures/handlers/AccessibilityDisclosure.kt`, the only code that opens Accessibility settings). Answers: Usage =
**App functionality**; Sensitive data = **No**. Description to paste:

> Harbor is a home screen (launcher). Its accessibility service is optional and off by default. It is used only to
> perform system actions the user assigns to home screen gestures: lock the screen (double tap), open notifications,
> open Quick Settings or open recent apps, which Android offers to a launcher only through performGlobalAction. Before
> Harbor opens Accessibility settings it shows a prominent disclosure explaining this and that no screen content is
> read and no data is collected or shared, and the user must tap Accept; Decline leaves the service off. The service
> configuration requests no event types and no window content.

Video (portrait, about 30 to 45 seconds, fresh install of the Play build with Harbor as the default home app):
1. Harbor's home screen. Double-tap an empty area (double tap = Sleep by default).
2. The "Allow Harbor to use Accessibility?" sheet appears. Pause about 5 seconds; scroll it if it is cut off.
3. Tap **Decline**. Double-tap again to show nothing was enabled and the sheet returns.
4. Tap **Accept**. Android's Accessibility settings open. Tap Harbor, turn on "Use Harbor", allow Android's prompt.
5. Go home and double-tap: the screen locks.

**READ_CONTACTS** (Sensitive app permissions → Contacts; required from targetSdk 37). Optional: Android asks the first
time search opens, and declining only hides People results. Description to paste:

> Harbor is a launcher with a universal search bar. When the user allows contacts access, Harbor matches the text
> they type against the names in their contacts and shows matching people as they type, so they can call or message
> them from search, as the system launcher does. This needs read access to contact names, numbers and photos to
> search them; the Contact Picker cannot provide search-as-you-type results. Contacts are read on the device only,
> never uploaded, stored by Harbor or shared.

**Foreground service:** none declared in the Play build; nothing to declare.

**Device admin** (double-tap to sleep fallback, `force-lock` only): no declaration form; it is described in the app.

## 6. Policy risks to know about

- **Discover feed** (Gabriel, 2026-12-09, replaces "hidden on Play"): the Play build uses Harbor Feed when it is
  installed (same signing key as GitHub). Without it, swiping right opens Discover in the Google app
  (`GoogleAppFeed.kt`). Feed status tells Play users Harbor Feed exists on GitHub and links to the README section;
  there is no download button or installer. This is a policy gray area Gabriel accepted (Lawnchair does the same on
  Play with Lawnfeed). If Play review objects, drop the GitHub mention from `harbor_feed_status_play_google_app` and
  the link in `FeedStatusPreference.kt`; the Google app fallback can stay.
- **Trademarks:** the listing avoids "Pixel" and "Google" in the title, short description and graphics; the long
  description does not claim affiliation. Keep it that way.
- **Licences:** Harbor includes GPL-3 files from Lawnchair. Publishing on Play is fine because the full source is
  public on GitHub; keep the repository public and the licence notices (Settings → About → Acknowledgements).
- **Recents and gesture animations** come from Quickstep, which works only when Android treats the app as the
  recents provider. On a normal install they stay with the system launcher; the listing says so.
- **Signature permissions** inherited from Launcher3 (STATUS_BAR, WRITE_SECURE_SETTINGS and others) are never
  granted to a Play app. Play normally ignores them; if review complains, add them to the list in `play/play.gradle`.
- **16 KB page size:** Play requires native libraries aligned for 16 KB pages for apps targeting Android 15+. Check
  with `zipalign -c -P 16 -v 4` on an APK built from the bundle (or Play Console's App bundle explorer).

## 7. Store listing

Files are in `play/listing/` (also in the project files folder `play-store/`):

| Field | Value or file | Limit |
|---|---|---|
| App name | `en-US/title.txt`: Harbor Launcher | 30 |
| Short description | `en-US/short_description.txt` | 80 |
| Full description | `en-US/full_description.txt` | 4000 |
| App icon | `icon-512.png` (512×512, 32-bit PNG) | |
| Feature graphic | `feature-graphic-1024x500.png` | |
| Phone screenshots | 2 to 8, made with `frame_screenshots.js` from clean screenshots | 9:16 |
| Tablet screenshots | optional; needed to be featured for tablets and foldables | |
| Category | Personalization | |
| Tags | Launcher, Home screen, Personalization | |
| Contact email | Gabriel's support address (shown publicly) | |
| Website | `https://github.com/gabiilie95/Pebble-Launcher` | |

Screenshot plan (captions are in `frame_screenshots.js`), with a neutral wallpaper and no personal data:
1. Home screen with At a Glance and a few widgets
2. Cloud sync page with two devices in a group
3. Layout import review screen
4. At a Glance with weather and an event
5. Search with app and web results
6. Cloud backups list
7. Home screen settings (icons, grid)
8. Two devices with the same wallpaper (after wallpaper sync ships)

## 8. Automatic uploads to internal testing

Every release build of `harbor.yml` (a final `vX.Y.Z` or an RC `vX.Y.Z-rcN`) uploads `Harbor-<tag>-play.aab` to
Play's **internal testing** track after the GitHub release is created. Production stays manual: Gabriel promotes
the release in the Play Console (Test and release > Internal testing > Promote release > Production). Without the
`PLAY_SERVICE_ACCOUNT_JSON` secret the upload step is skipped.

- **What's new** comes from `play/whatsnew/<X.Y.Z>/whatsnew-en-US` (one file per locale, `whatsnew-<locale>`,
  at most 500 characters). RCs use the notes of the version they lead up to. Add the file in the release PR,
  next to the `harborVersion` bump. If it is missing, the upload goes ahead without notes and the run warns.
- **versionCodes** come from the tag (section 1), so rc1 < rc2 < final and every upload is higher than the one
  before. Play rejects a versionCode it has already seen, so re-running the same tag fails at the upload step only.

- **Open testing** (Gabriel, 2026-12-16: "Always push to open testing"): after the internal testing upload, every
  release build also promotes the same release to open testing. To retry a promotion, run Harbor APK manually with
  `play_open_testing_tag` set to an uploaded tag (for example `v1.0.4-rc5`). It builds nothing and copies that
  release, with its What's new, from internal testing to open testing. The open testing track needs its countries
  set up in the Play Console once.

One-time setup (Gabriel):

1. Google Cloud Console, in the `harbor-launcher` project: APIs and services > Library > enable **Google Play
   Android Developer API**.
2. IAM and admin > Service accounts > Create service account (for example `play-publisher`), no roles needed.
   Open it > Keys > Add key > Create new key > JSON. A file downloads.
3. Play Console > Users and permissions > Invite new users > paste the service account's email > App permissions >
   add Harbor Launcher > tick **Release apps to testing tracks** (and **Manage testing tracks and edit tester
   lists**) > Invite user. It can take up to a day before Play accepts the key.
4. GitHub > repository Settings > Secrets and variables > Actions > New repository secret
   `PLAY_SERVICE_ACCOUNT_JSON`, value: the whole JSON file. Then delete the downloaded file.
