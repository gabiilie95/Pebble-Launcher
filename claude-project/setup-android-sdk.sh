#!/usr/bin/env bash
# [Harbor] Installs what a fresh Linux container needs to build Harbor:
# the Android command-line tools, the SDK packages pinned in claude-project/PROJECT_NOTES.md §5,
# the systemui submodule, and local.properties. Safe to run more than once.
#
# Usage (from anywhere):  bash claude-project/setup-android-sdk.sh
# Cloud environment setup script: paste the same command, prefixed with `cd <repo> &&`, or the body of this file.
set -euo pipefail

ANDROID_HOME="${ANDROID_HOME:-/root/android-sdk}"
CMDTOOLS_ZIP_URL="https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip"
PACKAGES=("platforms;android-37.2" "build-tools;37.0.0" "platform-tools")
REPO_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

retry() {
  local n=0
  until "$@"; do
    n=$((n + 1))
    if [ "$n" -ge 4 ]; then return 1; fi
    echo "Retrying ($n) in $((n * 15))s: $*" >&2
    sleep $((n * 15))
  done
}

if ! command -v java >/dev/null 2>&1; then
  echo "JDK 21 is required (apt-get install -y openjdk-21-jdk-headless)." >&2
  exit 1
fi

SDKMANAGER="$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager"
if [ ! -x "$SDKMANAGER" ]; then
  tmp="$(mktemp -d)"
  retry curl -fsSL -o "$tmp/cmdtools.zip" "$CMDTOOLS_ZIP_URL"
  mkdir -p "$ANDROID_HOME/cmdline-tools"
  unzip -q "$tmp/cmdtools.zip" -d "$tmp"
  rm -rf "$ANDROID_HOME/cmdline-tools/latest"
  mv "$tmp/cmdline-tools" "$ANDROID_HOME/cmdline-tools/latest"
  rm -rf "$tmp"
fi

yes | "$SDKMANAGER" --sdk_root="$ANDROID_HOME" --licenses >/dev/null || true
retry "$SDKMANAGER" --sdk_root="$ANDROID_HOME" "${PACKAGES[@]}" >/dev/null

# Maven Central answers 429 to the shared cloud egress most of the time. Google's mirror of it does not, so put it
# first for this machine's Gradle (user-level init script; nothing in the repo changes).
mkdir -p "$HOME/.gradle/init.d"
cat > "$HOME/.gradle/init.d/maven-central-mirror.gradle" <<'EOF'
def mirror = 'https://maven-central.storage-download.googleapis.com/maven2/'
beforeSettings { settings ->
    settings.pluginManagement.repositories { maven { name = 'MavenCentralMirror'; url = mirror } }
    settings.dependencyResolutionManagement.repositories { maven { name = 'MavenCentralMirror'; url = mirror } }
}
// JitPack groups (com.github.*) also 429 on Maven Central, which stops resolution before JitPack is asked; only
// look for them on JitPack (clikt, com.github.ajalt, really is on Maven Central).
settingsEvaluated { settings ->
    settings.dependencyResolutionManagement.repositories.all { repo ->
        if (repo instanceof MavenArtifactRepository && !repo.url.toString().contains('jitpack')) {
            repo.content { excludeGroupByRegex('com\\.github\\.(?!ajalt).*') }
        }
    }
}
EOF

cd "$REPO_DIR"
if [ -d .git ]; then
  retry git submodule update --init --depth 1
fi
echo "sdk.dir=$ANDROID_HOME" > local.properties

echo "Android SDK ready at $ANDROID_HOME. Build with: ./gradlew assembleLawnWithQuickstepHarborDebug"
