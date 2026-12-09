# Import a home screen from screenshots

Settings → **Import from screenshots** copies another launcher's home screen (for example Pixel
Launcher's) into Harbor. A normal app cannot read another launcher's layout, so Harbor reads pictures
of it instead.

## Using it

On first run Harbor offers this once ("Bring your home screen from your old launcher", Import or
Skip). After that it is in Settings → Import from screenshots.

1. On the old launcher, take a screenshot of each home screen page. Or record the screen while you
   swipe slowly through the pages and open each folder, pausing about a second on each.
2. In Harbor: Settings → Import from screenshots → **Choose screenshots or recordings**. Pick the
   first page first; pages keep the order you pick them in.
3. Check the preview. Each page shows its screenshot with a box over every app, folder and widget
   found on it: green when matched, red when unsure.
   - Tap a box to change the app, remove it, or turn it into a folder.
   - Red boxes were not recognised. Pick the app, or they are left out.
   - Widgets are found too. Tap one to pick which installed widget it is: the likely ones (right
     size, similar preview, named by text on it) come first, then all widgets.
   - Each page can be a home screen page, **Skip**, or **Contents of <folder>**. A frame or
     screenshot of an opened folder is detected automatically: Pixel-style launchers show the
     folder's name (or "Edit Name" for a folder without one) below its apps. Big folders that page
     sideways give one page per folder page, and all of them fill the same folder.
   - The dock row is matched by icon only, since dock icons have no names. Tap a slot to change it.
   - If positions look shifted, set **Columns in the screenshots** to the old launcher's grid width.
   - Blue boxes were picked by Gemini (see below). Check them like any other.
4. Choose **Replace it** or **Add as new pages**, then **Apply to home screen**.
5. **Undo last import** puts back the layout from before the import (the launcher restarts).

### Gemini check (optional)

**Check unsure items with Gemini** (on the first import screen and under Options) adds a pass after
Harbor's own matching:

- **On this phone** (the default): Gemini Nano through ML Kit's GenAI Prompt API. Nothing leaves the
  phone. It needs a phone with Gemini Nano (recent Pixels); elsewhere it does nothing. When Nano can
  be downloaded, the first import starts the download and the next one uses it.
- **Also in the cloud**: Nano when the phone has it, otherwise Gemini in the cloud through Firebase
  AI Logic (Gemini Developer API), which sends the screenshots to Google. Off until chosen. It needs,
  once, in the Firebase console: **AI Logic → Get started → Gemini Developer API**. If the Firebase
  API key is restricted in Google Cloud, allow the "Firebase AI Logic API" on it too.

For each page, the items Harbor is unsure about (unmatched, or matched below 0.85) are boxed and
numbered on the screenshot, and Gemini picks for each one of the up to 6 likeliest apps or widgets
(`GeminiCheck` in sync-core builds the prompt and reads the answer). It can only choose from that
list, so it cannot invent an app, and it never removes anything.

The imported layout is an ordinary layout: it syncs to the device's group and is included in backups.

## How it works

- `MediaFrames`: decodes screenshots; samples recordings 4 times a second and keeps one frame per
  moment the screen held still (`FrameSelector`), skipping pages already seen.
- `ScreenshotAnalyzer`: ML Kit text recognition with the **bundled** Latin model (on device, no
  network). `GridDetector` turns OCR lines into labels, drops the status bar and widget text (dates,
  times, temperatures, prices, percentages), infers the column pitch from all pages together (grids
  are centred), and counts rows from the top of the grid, so rows below a widget land correctly.
  A label centred between two columns is a 2×2 big folder (or widget text, dropped when no app
  icons are inside).
- `FrameReader` / `FolderPanels`: sort frames into home pages and opened folders. The analyzer
  measures how bright each word is drawn; launchers dim the home screen behind an opened folder, so
  a frame whose home labels are dimmed is an opened folder, and its bright labels are the folder's
  apps (text drawn inside icons, like "HBO max", is dropped). The folder's name is the text below
  them, or "Edit Name" for a folder without one. Without brightness (tests, older fixtures) the
  title alone is used. A home page seen again is dropped as a repeat.
- Folders are linked to their opened pages by name, or by the apps their preview icon shows. A
  label that read as an app's or as nothing becomes a folder once its opened page is seen. An opened
  folder that matches nothing on the home pages is kept as a folder in the first free cell of the
  page it was opened from.
- `FrameSelector` compares frames region by region, so opening a folder or paging inside one counts
  as a new frame, while a page seen again (a ticking clock aside) does not.
- The installed app list (`InstalledAppIndex`) must load on the launcher's model thread: the icon
  cache refuses other threads. Loading it elsewhere left the list empty, which is why nothing matched
  in the first build.
- Matching: `NameMatcher` (normalisation, ellipsis truncation, OCR confusions, edit distance) plus
  `IconDescriptor` (colour and brightness pattern of the inside of the icon, compared with the icon
  Harbor draws for each installed app), combined by `MatchResolver`. It prefers leaving an item as
  "?" to guessing: a full name needs an icon that is not clearly another app's (a folder named
  "Google" is not the Google app), a partly read name needs an icon that looks like the app, and an
  icon alone must match closely. Text with no real evidence (widget text, contact names) is left out.
  A label whose icon contains 2 to 4 recognisable small app icons becomes a folder.
- Widgets: `WidgetRegions` finds them in cells that hold no app or folder but have text or long
  straight edges (widget backgrounds and frames; wallpapers rarely have them), then picks the best
  split of those cells into rectangles, so two widgets side by side stay apart. At a Glance is left
  out. `InstalledWidgetIndex` lists every installed widget in every profile and renders its preview
  (preview layout, preview image, or the launcher's placeholder); `WidgetMatcher` compares the
  screenshot crop with those previews (`LookDescriptor`), the text on the widget with the widget's
  and app's names, and the size with the widget's size range. Only a clear winner is taken; the rest
  are left for the user to pick. A widget is written as a restored widget (`APPWIDGET_ID` -1), and
  Launcher3 binds it on load, or shows "tap to set up" when Harbor may not bind widgets yet.
- `LayoutMapper` fits pages to this device's grid: positions are kept where they fit, squeezed when
  the grid is smaller, moved to the nearest free cell on collisions, and spilled onto extra pages, so
  nothing is dropped. The first page keeps its top row free for At a Glance when it is on.
- `LayoutImportWriter` saves the current layout to `filesDir/harbor-import/before-import.zip` (for
  Undo), writes rows to the favorites table through `ModelDbController` (which fires the cloud sync
  change listener) and reloads the model.

The pure logic is in `sync-core/src/main/kotlin/com/ilieinc/harborlauncher/layoutimport/core/` with unit tests;
the Android code is in `launcher/src/com/ilieinc/harborlauncher/layoutimport/` and the screen is
`LayoutImportPreferences.kt`.

## Limits

- Labels must be visible on the home screen; launchers with hidden labels give only dock-style
  icon matching, which is not run on the workspace yet.
- Widget identification compares a live widget with its preview, which often looks different, so
  many widgets need picking by hand. The widget's own settings (which clock, which contact) are not
  carried over. In **Replace it** mode existing widgets are removed.
- Themed (monochrome) icons on the screenshot match less well than full-colour icons, which matters
  only for the dock and for folder previews.
- Folders only get the apps visible in their 2×2 preview, unless a screenshot or recording of the
  opened folder is included.
- An unnamed folder that is opened in a recording but whose preview icons were not recognised stays
  unlinked; pick its folder on the page card.
- The Gemini check has not run on a device: the prompt and answer parsing are unit tested, the rest
  only compiles. The cloud model name is `gemini-flash-latest` (`ImportGemini.CLOUD_MODEL`).
- Verified so far: the sync-core unit tests pass, including fixtures measured from real Pixel
  Launcher screenshots and frames of a screen recording (grid, widgets, folders, opened named,
  unnamed and multi-page folders), and real icon crops. Widget detection finds all five widgets on
  four real screenshots and a recording frame with the right size and position (checked locally;
  the screenshots are not committed). The debug APK builds. The ML Kit, icon and widget
  matching parts run only on a device and have not been tried there yet.
