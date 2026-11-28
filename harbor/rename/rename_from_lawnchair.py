#!/usr/bin/env python3
"""[Harbor] Renames Lawnchair's code identity to Harbor's, mechanically and repeatably.

Run from the repository root on a clean tree:

    python3 harbor/rename/rename_from_lawnchair.py

What it does:
- Moves the Kotlin/Java package `app.lawnchair` to `com.ilieinc.harborlauncher` (files move too), and folds the
  fork's own `app.lawnchair.harbor` package into that root. Harbor's earlier ID `io.github.gabiilie95.harbor` (app ID
  and the feed module's package) becomes `com.ilieinc.harborlauncher` too.
- Moves the `lawnchair/` source root to `launcher/`.
- Renames identifiers that contain "Lawnchair" (LawnchairLauncher -> HarborLauncher, Theme.Lawnchair ->
  Theme.Harbor, lawnchairApp -> harborApp, ...) and the few resources named after it.
- Changes the settings deep link scheme from lawnchair:// to harbor://.

What it deliberately keeps:
- The word "Lawnchair" on its own: copyright headers, licence text, credits and string resources (string text is
  rebranded at build time by harbor/branding.gradle, in every locale).
- URLs, and the GitHub organisation name LawnchairLauncher.
- Names that other apps or stored data depend on: the icon pack intents `app.lawnchair.icons.THEMED_ICON` and
  `app.lawnchair.APPLY_ICONS`, the
  Lawnicons and Lawnfeed package names, and preference keys that already hold users' values.
- `app.lawnchair.icons.*` classes and functions that live in the platform_frameworks_libs_systemui submodule, which
  is Lawnchair's repository and is not edited here.

It is idempotent: running it again on an already renamed tree changes nothing. Re-run it after importing a newer
Lawnchair snapshot (see claude-project/PROJECT_NOTES.md, "Updating from upstream"), then run `./gradlew
spotlessApply` to re-sort imports.
"""

import os
import re
import subprocess
import sys

NEW_PKG = "com.ilieinc.harborlauncher"
NEW_PATH = NEW_PKG.replace(".", "/")
OLD_ROOT_DIR = "lawnchair"
NEW_ROOT_DIR = "launcher"

SELF = "harbor/rename/rename_from_lawnchair.py"
# Files whose text must stay as written (licences, notices).
SKIP_CONTENT = {SELF, "LICENSE.txt", "NOTICE.md", ".gitmodules"}

# Classes and top-level functions in package app.lawnchair.icons that the submodule defines.
SUBMODULE_ICON_SYMBOLS = [
    "ClockMetadata",
    "ExtendedBitmapDrawable",
    "FixedScaleDrawable",
    "CustomAdaptiveIconDrawable",
    "IconPreferencesKt",
    "shouldWrapAdaptive",
    "shouldTransparentBGIcons",
    "shouldShadowBGIcons",
    "isThemedIconsEnabled",
    "shouldTintIconPackBackgrounds",
    "shouldForceMonochrome",
    "getCustomAppNameForComponent",
    "getWrapperBackgroundColor",
]
_sym = "|".join(SUBMODULE_ICON_SYMBOLS)

# Text that is protected from every rule below (replaced by a placeholder, then restored).
PROTECT = [
    re.compile(r"https?://[^\s\"'<>()\[\]`]+"),
    re.compile(r"LawnchairLauncher/[\w./-]*"),
    re.compile(r"\"LawnchairLauncher\""),
    re.compile(r"app[./]lawnchair[./]icons[./](?:%s)\b" % _sym),
    re.compile(r"app\.lawnchair\.icons\.THEMED_ICON"),
    re.compile(r"app\.lawnchair\.APPLY_ICONS"),  # icon pack apps send this to apply themselves
    re.compile(r"app\.lawnchair\.(?:lawnicons|lawnfeed|play|nightly)\b"),
    re.compile(r"applicationId\s+['\"]app\.lawnchair['\"]"),
    re.compile(r"pref_lawnchairMajorVersion"),
    re.compile(r"lawnchair_prediction_use_weighted_usage"),
    re.compile(r"Lawnchair_Backup"),
    re.compile(r"harbor_lawnchair_\w+"),
]

# Resources named after Lawnchair. Not prefixed harbor_, because branding.gradle leaves harbor_* strings alone.
RESOURCE_NAMES = {
    "lawnchair_bug_report": "app_bug_report",
    "managed_by_lawnchair": "managed_by_app",
    "lawnchair_actions": "app_actions",
    "lawnchair_action_failed": "app_action_failed",
    "lawnchair_dialog_corner_radius": "app_dialog_corner_radius",
    "smartspace_mode_lawnchair": "smartspace_mode_builtin",
    "hotseat_mode_lawnchair": "hotseat_mode_builtin",
    "prediction_mode_lawnchair": "prediction_mode_builtin",
    # Backup proto field: same field number, so existing backups still read.
    "lawnchair_version": "harbor_version",
}

CODE_EXT = {".kt", ".kts", ".java", ".aidl", ".proto", ".gradle", ".pro", ".flags", ".txt", ".toml", ".xml",
            ".yml", ".yaml", ".json", ".json5", ".properties", ".cfg", ".py", ".sh", ".bp", ".md"}


def git_files():
    out = subprocess.check_output(["git", "ls-files", "-z"]).decode()
    files = [f for f in out.split("\0") if f]
    # Submodules show up as gitlinks; skip anything that is a directory.
    return [f for f in files if os.path.isfile(f) and not os.path.islink(f)]


def is_strings_file(path):
    parts = path.split("/")
    return len(parts) >= 2 and parts[-2].startswith("values") and parts[-1].startswith("strings")


def new_path_for(path):
    p = path
    # The fork's own package folds into the new root package.
    p = re.sub(r"(^|/)app/lawnchair/harbor/", r"\1" + NEW_PATH + "/", p)
    p = re.sub(r"(^|/)app/lawnchair(/|$)", r"\1" + NEW_PATH + r"\2", p)
    p = p.replace("schemas/app.lawnchair.", "schemas/" + NEW_PKG + ".")
    p = re.sub(r"(^|/)io/github/gabiilie95/harbor(/|$)", r"\1" + NEW_PATH + r"\2", p)
    if p.startswith(OLD_ROOT_DIR + "/"):
        p = NEW_ROOT_DIR + p[len(OLD_ROOT_DIR):]
    d, b = os.path.split(p)
    b = rename_identifiers(b)
    if b == "lawnchair.proto":
        b = "harbor.proto"
    return os.path.join(d, b) if d else b


COMPOUND = re.compile(r"(?<![A-Za-z0-9_])([A-Za-z0-9_]*)Lawnchair([A-Za-z0-9_]*)")
LOWER_CAMEL = re.compile(r"(?<![A-Za-z0-9_])lawnchair([A-Z][A-Za-z0-9_]*)")
STYLES = re.compile(r"(?<![A-Za-z0-9_])((?:Base\.)?Theme|TextAppearance)\.Lawnchair(?![A-Za-z0-9_])")


def rename_identifiers(text):
    def compound(m):
        if not m.group(1) and not m.group(2):
            return m.group(0)  # the bare word: credits, comments, copyright
        return m.group(1) + "Harbor" + m.group(2)

    text = COMPOUND.sub(compound, text)
    text = LOWER_CAMEL.sub(lambda m: "harbor" + m.group(1), text)
    text = STYLES.sub(lambda m: m.group(1) + ".Harbor", text)
    return text


def transform(path, text):
    held = []

    def hold(m):
        held.append(m.group(0))
        return "\u0000%d\u0000" % (len(held) - 1)

    for rx in PROTECT:
        text = rx.sub(hold, text)

    text = re.sub(r"\bapp([./])lawnchair\1harbor\b", lambda m: NEW_PKG if m.group(1) == "." else NEW_PATH, text)
    text = re.sub(r"\bapp\.lawnchair\b", NEW_PKG, text)
    # Harbor's earlier application ID / package (Gabriel chose com.ilieinc.harborlauncher on 2026-11-28).
    text = re.sub(r"\bio\.github\.gabiilie95\.harbor\b", NEW_PKG, text)
    text = re.sub(r"\bio/github/gabiilie95/harbor\b", NEW_PATH, text)
    # Also JVM type descriptors such as Lapp/lawnchair/Foo; in baseline profiles.
    text = re.sub(r"(?:(?<![A-Za-z0-9_])|(?<=L))app/lawnchair\b", NEW_PATH, text)
    text = re.sub(r"(?<![\w./-])" + OLD_ROOT_DIR + r"/(src|res|aidl|assets|protos|AndroidManifest\.xml)",
                  NEW_ROOT_DIR + r"/\1", text)

    for old, new in RESOURCE_NAMES.items():
        text = re.sub(r"(?<![A-Za-z0-9_])%s(?![A-Za-z0-9_])" % old, new, text)

    if not is_strings_file(path) and not path.endswith(("README.md",)):
        text = rename_identifiers(text)

    # Settings deep link.
    text = text.replace('"lawnchair://settings"', '"harbor://settings"')
    text = text.replace('android:scheme="lawnchair"', 'android:scheme="harbor"')
    if path == "settings.gradle":
        text = text.replace('rootProject.name = "lawnchair"', 'rootProject.name = "harbor"')

    text = re.sub("\u0000(\\d+)\u0000", lambda m: held[int(m.group(1))], text)
    return text


IMPORT_RX = re.compile(r"^import (%s)\.([A-Za-z0-9_]+)\s*$" % re.escape(NEW_PKG), re.M)


def tidy_kotlin(path, text):
    pkg = re.search(r"^package\s+([\w.]+)", text, re.M)
    if not pkg:
        return text
    pkg = pkg.group(1)
    if path.endswith(".kt") and pkg == NEW_PKG:
        # Folding app.lawnchair.harbor into the root leaves same-package imports behind.
        text = IMPORT_RX.sub(lambda m: "" if m.group(2)[0].isupper() else m.group(0), text)
        text = re.sub(r"\n{3,}import", "\n\nimport", text)
    if pkg == NEW_PKG + ".icons":
        # These used the submodule's app.lawnchair.icons symbols without an import (same package before).
        body = re.sub(r"^(package|import) .*$", "", text, flags=re.M)
        needed = []
        for s in SUBMODULE_ICON_SYMBOLS:
            if s == "IconPreferencesKt" and path.endswith(".kt"):
                continue
            if re.search(r"(?<![\w.])%s\b" % s, body) and not re.search(r"^import app\.lawnchair\.icons\.%s\b" % s, text, re.M):
                needed.append(s)
        if needed:
            semi = ";" if path.endswith(".java") else ""
            lines = "".join("import app.lawnchair.icons.%s%s\n" % (s, semi) for s in needed)
            text = re.sub(r"^(package [^\n]*\n)\n?", lambda m: m.group(1) + "\n" + lines, text, count=1, flags=re.M)
    return text


def main():
    if subprocess.check_output(["git", "status", "--porcelain", "--untracked-files=no"]).strip():
        sys.exit("Commit or stash your changes first; this script rewrites the tree.")

    files = git_files()
    changed = 0
    for path in files:
        if path in SKIP_CONTENT:
            continue
        ext = os.path.splitext(path)[1]
        if ext not in CODE_EXT and os.path.basename(path) not in ("Android.bp",):
            continue
        try:
            with open(path, encoding="utf-8") as f:
                text = f.read()
        except UnicodeDecodeError:
            continue
        new = tidy_kotlin(path, transform(path, text)) if ext in (".kt", ".java") else transform(path, text)
        if new != text:
            with open(path, "w", encoding="utf-8") as f:
                f.write(new)
            changed += 1

    moved = 0
    for path in files:
        dest = new_path_for(path)
        if dest != path:
            if os.path.exists(dest):
                sys.exit("Refusing to overwrite %s (from %s)" % (dest, path))
            os.makedirs(os.path.dirname(dest) or ".", exist_ok=True)
            subprocess.check_call(["git", "mv", path, dest])
            moved += 1

    # Remove directories the moves emptied.
    for root in (OLD_ROOT_DIR, "sync-core", "compatLib", "baseline-profile", "systemUI", "tests", "schemas",
                 "hidden-api", "src"):
        for dirpath, dirnames, filenames in os.walk(root, topdown=False):
            if not os.listdir(dirpath):
                os.rmdir(dirpath)

    print("Rewrote %d files, moved %d files." % (changed, moved))


if __name__ == "__main__":
    main()
