#!/usr/bin/env bash
# Pulls recent Harbor crashes from Firebase Crashlytics, for the daily crash check (see CRASH_WATCH.md).
#
#   bash claude-project/crash-check.sh [days] [out-dir]
#
# Needs HARBOR_CRASHLYTICS_KEY: the JSON key of a service account with the "Firebase Crashlytics Viewer" role
# in the harbor-launcher Firebase project (read-only). Writes, for every Android app of the project:
#   <out>/<appId>/top-issues.json        top issues of the last [days] days (default 7)
#   <out>/<appId>/events-<issueId>.json  the latest event (stack trace, device, version) of each of those issues
# Reports hold no personal data (CrashReporting.kt), but keep them out of the public repo and its issues anyway.
set -euo pipefail

DAYS="${1:-7}"
OUT="${2:-/tmp/harbor-crashes}"
PROJECT="${HARBOR_FIREBASE_PROJECT:-harbor-launcher}"
FIREBASE="npx --yes firebase-tools@15.40.0"

if [[ -z "${HARBOR_CRASHLYTICS_KEY:-}" ]]; then
  echo "HARBOR_CRASHLYTICS_KEY is not set: add the service account key to the cloud environment (CRASH_WATCH.md)." >&2
  exit 2
fi

KEY_FILE="$(mktemp)"
trap 'rm -f "$KEY_FILE"' EXIT
printf '%s' "$HARBOR_CRASHLYTICS_KEY" > "$KEY_FILE"
export GOOGLE_APPLICATION_CREDENTIALS="$KEY_FILE"

START="$(date -u -d "-${DAYS} days" +%Y-%m-%d)"
mkdir -p "$OUT"

APPS="$($FIREBASE apps:list ANDROID --project "$PROJECT" --json | python3 -c '
import json, sys
for app in json.load(sys.stdin).get("result", []):
    print(app["appId"], app.get("packageName", ""))
')"

while read -r APP_ID PACKAGE; do
  [[ -z "$APP_ID" ]] && continue
  DIR="$OUT/$APP_ID"
  mkdir -p "$DIR"
  echo "== $PACKAGE ($APP_ID)"
  $FIREBASE crashlytics:reports:get topIssues --app "$APP_ID" --project "$PROJECT" \
    --start-time "$START" -n 25 -o "$DIR/top-issues.json" > /dev/null
  ISSUES="$(python3 - "$DIR/top-issues.json" <<'PY'
import json, sys
data = json.load(open(sys.argv[1]))
seen = set()
def walk(node):
    if isinstance(node, dict):
        issue = node.get("issue")
        if isinstance(issue, dict) and issue.get("id") and issue["id"] not in seen:
            seen.add(issue["id"])
            print(issue["id"], node.get("metrics", [{}])[0].get("eventsCount", "?") if node.get("metrics") else "?",
                  issue.get("errorType", ""), issue.get("title", "")[:80], "|", issue.get("subtitle", "")[:80])
        for v in node.values():
            walk(v)
    elif isinstance(node, list):
        for v in node:
            walk(v)
walk(data)
PY
)"
  if [[ -z "$ISSUES" ]]; then
    echo "   no crashes since $START"
    continue
  fi
  echo "$ISSUES" | sed 's/^/   /'
  while read -r ISSUE_ID _; do
    $FIREBASE crashlytics:events:list --app "$APP_ID" --project "$PROJECT" --issue-id "$ISSUE_ID" \
      --start-time "$START" -n 1 --max-frames 60 -o "$DIR/events-$ISSUE_ID.json" > /dev/null || true
  done <<< "$ISSUES"
done <<< "$APPS"

echo "Saved to $OUT"
