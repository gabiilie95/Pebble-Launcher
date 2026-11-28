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
3. Check the preview:
   - Tap an item to change the app, remove it, or turn it into a folder.
   - Items with a red **?** were not recognised. Pick the app, or they are left out.
   - Each page can be a home screen page, **Skip**, or **Contents of <folder>** (a recording that
     opens a folder is detected automatically when the folder's name shows above its apps).
   - The dock row is matched by icon only, since dock icons have no names. Tap a slot to change it.
   - If positions look shifted, set **Columns in the screenshots** to the old launcher's grid width.
4. Choose **Replace it** or **Add as new pages**, then **Apply to home screen**.
5. **Undo last import** puts back the layout from before the import (the launcher restarts).

The imported layout is an ordinary layout: it syncs to the device's group and is included in backups.

## How it works

- `MediaFrames`: decodes screenshots; samples recordings 4 times a second and keeps one frame per
  moment the screen held still (`FrameSelector`), skipping pages already seen.
- `ScreenshotAnalyzer`: ML Kit text recognition with the **bundled** Latin model (on device, no
  network). `GridDetector` turns words into labels, drops the status bar, clock, date and weather
  text, infers the column pitch and count (grids are centred) and assigns each label a cell.
- Matching: `NameMatcher` (normalisation, ellipsis truncation, OCR confusions, edit distance) plus
  `IconDescriptor` (colour and brightness pattern of the inside of the icon, compared with the icon
  Harbor draws for each installed app), combined by `MatchResolver`. A label that is not an app name
  and whose icon contains 2 to 4 recognisable small app icons becomes a folder.
- `LayoutMapper` fits pages to this device's grid: positions are kept where they fit, squeezed when
  the grid is smaller, moved to the nearest free cell on collisions, and spilled onto extra pages, so
  nothing is dropped. The first page keeps its top row free for At a Glance when it is on.
- `LayoutImportWriter` saves the current layout to `filesDir/harbor-import/before-import.zip` (for
  Undo), writes rows to the favorites table through `ModelDbController` (which fires the cloud sync
  change listener) and reloads the model.

The pure logic is in `sync-core/src/main/kotlin/app/lawnchair/layoutimport/core/` with unit tests;
the Android code is in `lawnchair/src/app/lawnchair/layoutimport/` and the screen is
`LayoutImportPreferences.kt`.

## Limits

- Labels must be visible on the home screen; launchers with hidden labels give only dock-style
  icon matching, which is not run on the workspace yet.
- Widgets are not imported. In **Replace it** mode existing widgets are removed.
- Themed (monochrome) icons on the screenshot match less well than full-colour icons, which matters
  only for the dock and for folder previews.
- Folders only get the apps visible in their 2×2 preview, unless a screenshot or recording of the
  opened folder is included.
- Verified so far: the sync-core unit tests pass and the debug APK builds (with the first-compile
  fixes from the build thread applied locally). Not yet tried on a device.
