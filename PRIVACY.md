# Harbor privacy policy

_Last updated: 4 December 2026_

Harbor is a home screen (launcher) app for Android, made by Gabriel Ilie and based on the open-source Lawnchair
launcher. This policy explains what Harbor does with your data. In short: Harbor works without an account, keeps
everything on your phone unless you turn on cloud sync, and never sells your data or shows ads.

## What stays on your phone

To work as a launcher, Harbor reads some information and uses it only on your device. None of it is sent to the
developer or stored anywhere else:

- **Your installed apps**, to show them on the home screen and in the app drawer, and to search them.
- **Recent apps in phone search.** With search history and recent apps enabled, Harbor remembers up to six
  personal apps you opened through the launcher. This list stays on your phone. You can turn it off or
  clear it in Search history settings.
- **App usage** (only if you grant usage access), to suggest apps.
- **Contacts** (only if you allow it), to show them in search results.
- **Calendar events** (only if you allow it), to show upcoming events in At a Glance.
- **Notifications** (only if you allow notification access), to show notification dots.
- **Screenshots or screen recordings you pick** for "Import a layout". By default they are read on your phone,
  using on-device text recognition and, where available, Gemini Nano.
- **Accessibility service** (only if you turn it on): used solely to perform the actions you set up for gestures,
  such as locking the screen or opening notifications or recent apps. Harbor does not read, store or share what is on
  your screen through it.

## What leaves your phone, and why

| Data | When | Sent to | Why |
|---|---|---|---|
| Your email address, name and account ID | You sign in for cloud sync | Google Firebase Authentication | To create and sign in to your Harbor account |
| Home screen layout, launcher settings, icon and folder customizations, the list of apps placed on it, and the names of your sync groups | Cloud sync is on | Google Cloud Firestore, in your account | To sync your layout between your devices and keep backups you can restore |
| Package names and display names of launchable TV apps | You join a TV sync group | Google Cloud Firestore, in your account | To show missing apps on other TVs and let you open their Google Play pages |
| Jellyfin and Seerr server addresses, including local host names or IP addresses | You use media servers in a TV sync group | Google Cloud Firestore, in your account | To suggest the server address on other TVs in the group. Each TV signs in separately. |
| Device name, model and type (phone, foldable, tablet or TV) | Cloud sync is on | Google Cloud Firestore, in your account | To show your devices and their sync groups |
| Home and lock screen wallpaper images | Wallpaper sync is on | Google Cloud Firestore, in your account | To use the same wallpaper on your other devices |
| Screenshots you picked, with the names of apps they might show | You turned on the cloud Gemini check in "Import a layout" and the phone has no on-device Gemini | Google's Gemini API through Firebase AI Logic | To identify apps and widgets the on-device matcher was unsure of |
| Approximate location (rounded to about 1 km) | You turned on the weather in At a Glance and allowed location | Open-Meteo (open-meteo.com) | To get the local weather forecast |
| What you type in search | Web suggestions are on | The search provider you chose (Google by default) | To show search suggestions |
| Crash reports: the error's stack trace, device model, Android version, free memory and storage, whether the device is rooted, Harbor's version and build, and random installation IDs (never your account, email, sync group, apps or layout) | Harbor crashes or freezes, while "Send crash reports" is on (Settings → About; on by default) | Google Firebase Crashlytics | To find and fix crashes |
| Nothing personal; a request for the newest version, and the download when you choose to update | GitHub builds only | GitHub | To check for and install app updates (Harbor and its Harbor Feed companion). The Google Play version does not do this. |

The Discover feed to the left of the home screen is shown by the Google app, under Google's own privacy policy.
Harbor does not receive or store anything from it.

Optional tips on the Google Play version are processed by Google Play. Harbor never sees your payment details and
stores no purchase data.

When you open a media connection dialog, Harbor can look for Jellyfin or Seerr on your local network. If you
have connected Jellyfin, Harbor can ask its Wholphin server plugin for the Seerr address. Harbor does not send
media passwords, tokens, cookies or API keys to Firestore. Disconnecting a server clears the local session.
The suggested address stays in the TV group until replaced or the group is deleted.

Data in your cloud account is readable only by you: Harbor's security rules only let the signed-in owner read or
write it. It is encrypted in transit (HTTPS) and at rest by Google Cloud. The developer does not look at it and does
not use it for anything other than providing sync.

Harbor does not use advertising, advertising IDs, analytics or tracking SDKs (crash reporting is the only
diagnostic, and you can turn it off; turning it off also deletes reports not yet sent), and does not sell or share your data
with anyone for their own purposes. The services above process data on Harbor's behalf or at your request, under
their own privacy policies: [Google](https://policies.google.com/privacy) (Firebase, Crashlytics, Gemini, Google search) and
[Open-Meteo](https://open-meteo.com/en/terms#privacy).

## How long data is kept

- Synced layouts and wallpapers: until they are replaced by a newer sync, or you delete them.
- Cloud backups: the newest 10 are kept; older ones are deleted automatically.
- Your account: until you delete it.
- Crash reports: 90 days.
- Screenshots sent for the Gemini check are not stored by Harbor; Google's handling is described in its terms for
  the Gemini API.

## Deleting your account and data

**In the app:** Settings → Cloud sync → **Delete my cloud data** removes your groups, devices, layouts, wallpapers and
backups from the cloud. **Delete my account** does the same and also deletes the account itself. The layout on your
phone is not touched. If Harbor asks you to sign in again first, sign out, sign back in and try again.

**Without the app:** email the developer at the contact address shown on Harbor's Google Play page, from the email
address of your Harbor account, with the subject "Delete my Harbor account". Your account and all its cloud data are
deleted within 30 days, and you get a confirmation.

Uninstalling Harbor removes everything it stored on that phone.

## Children

Harbor is not directed at children under 13 and does not knowingly collect their data.

## Changes

If this policy changes, the new version is published at this address with a new date. Significant changes are also
mentioned in the app's release notes.

## Contact

Questions about privacy: use the contact email on Harbor's Google Play page, or open an issue at
[github.com/gabiilie95/Pebble-Launcher/issues](https://github.com/gabiilie95/Pebble-Launcher/issues) (please don't
post personal details in a public issue).
