# Pixel Launcher feature parity: gap analysis

Written 2026-11-28 against the Lawnchair 16-dev base in this repo. "Present" means the code for it exists in this
tree (checked by reading the source, not on a device). Owner's priority: every Pixel Launcher feature first,
customization afterwards.

## 1. Already present (from Lawnchair / Launcher3)

| Pixel Launcher feature | Where it lives here |
|---|---|
| Pixel-style home screen, dock, folders, widgets, widget picker, long-press shortcuts | Launcher3 core (`src/`) |
| Swipe-up app drawer with A–Z list, work profile tab, private space | Launcher3 core, `LawnchairAlphabeticalAppsList` |
| App suggestions at the top of the drawer and in the dock | `predictions/` (Lawnchair's own usage-based predictor; the system predictor needs a privileged permission) |
| Drawer search: apps, shortcuts, contacts, settings, files, calculator, history, web suggestions | `search/algorithms/engine/provider/` |
| Search bar in the dock (Google, with mic and Lens, or other providers) | `qsb/` |
| Themed (monochrome) icons, icon shapes, Material You / Material 3 Expressive colours | `icons/`, `theme/` |
| Notification dots | Launcher3 + `NotificationManager` |
| Swipe down for notifications, double-tap to sleep, other gestures | `gestures/` |
| At a Glance replacement: date, Now Playing, battery/charging, flashlight | `smartspace/` (Lawnchair mode) |
| At a Glance from the Google app (weather + Google cards) when the Google app is installed | `SmartspaceWidgetReader`, "Google" mode |
| Swipe right for a feed | `FeedBridge`; on by default; release builds need the Harbor Feed app (`FEED.md`) |
| Home screen rotation, add new apps to home, lock layout, hide apps | preferences |
| Recents/Overview actions, app pairs, taskbar | `quickstep/`, only when Harbor is the system Recents provider (see limits) |

## 2. Missing, and planned

| Gap | Pixel behaviour | Plan |
|---|---|---|
| **Next alarm in At a Glance** | Alarm bell and time next to the date when an alarm is due within 12 hours | PR #3. Uses public `AlarmManager.getNextAlarmClock()`. Fills the existing (unused) extras row of the date card. |
| **Do Not Disturb indicator** | DND icon next to the date | PR #3. `NotificationManager.getCurrentInterruptionFilter()`, same extras row. |
| **Upcoming calendar events** | Card for the next event (starting soon or in progress) | PR #3. New `CalendarEventsProvider` reading `CalendarContract.Instances`, needs `READ_CALENDAR`. |
| **Weather without the Google app** | Temperature and condition icon next to the date | PR #3. New `WeatherProvider`: free Open-Meteo forecast API (no key) plus coarse location rounded to ~1 km; the Google app's reading wins when both exist. Pixel uses Google's weather service, which is not public. |
| **Timers and stopwatches** | Running timer shown in At a Glance | PR #3. New `TimerProvider`: reads the Clock app's ongoing timer notification through the existing notification listener. |
| **Dock search bar opens the full drawer search** (owner request) | Pixel's dock bar opens Google search; Gabriel wants the launcher's own search, with contacts and everything else | PR #3. "Match dock search bar actions" on by default, so the dock bar opens drawer search and the drawer bar shows the same logo, mic and Lens. People, shortcuts, settings, calculator, recent-search and file results (photos, videos, audio, and documents with All files access) on too. Contacts and media access are asked once on first use and can be declined; All files access stays an opt-in in Settings > Search > Files. |
| Wallpaper & style grid / icon options from the system picker | Pixel's picker talks to Pixel Launcher | Later. Launcher3's `GridCustomizationsProvider` exists; whether the system picker talks to a third-party launcher depends on the device. Needs a device test. |

## 3. Hard limits (cannot be matched by a normal app)

- **Gesture navigation, Recents and Overview** (Quickstep: Overview actions, app pairs, taskbar on phones and
  tablets, quick switch) only run inside the system-designated Recents provider. Harbor installed from an APK is
  not that. Workarounds: root plus a QuickSwitch-style module (Lawnchair documents this), or a custom ROM. Without
  them the system's own launcher keeps handling Recents.
- **Google's At a Glance cards** (flights, commute, doorbell, earthquake alerts, bedtime, packages) come from
  Google's private Smartspace service. Harbor can only show them by reading the Google app's At a Glance widget
  ("Google" mode, already present) or through Smartspacer.
- **Discover feed** (swipe right) is Google's proprietary overlay, shown by the Google app. The Google app only
  attaches it for system, Google-signed or debuggable launchers. Debug builds of Harbor connect directly; release
  builds go through Harbor's own bridge, the **Harbor Feed** companion app (`harbor-feed/`, see `FEED.md`).
- **System app predictions** (`AppPredictionManager`) need a permission only system apps or ADB can grant. Harbor
  falls back to its own usage-based predictor, which needs Usage access.
- **"Pause app"** in the long-press menu needs `SUSPEND_APPS`, a system-only permission.
- Pixel's **on-device search index** (screenshots, messages, Pixel-only results) is Android System Intelligence
  and not available to other apps.

## 4. Status of the PRs

See the PR list on GitHub. None of this has been compiled or run on a device yet (the first compile happens in a
separate thread); each PR says what was and was not checked.
