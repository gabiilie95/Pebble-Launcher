"""[Harbor] One-off Android TV open test. Never fall back to mobile tracks."""
import json
import os
import sys
from pathlib import Path

from google.auth.transport.requests import AuthorizedSession
from google.oauth2 import service_account

TRACK = "tv:beta"
VERSION = "1601000502"
HOST = "https://androidpublisher.googleapis.com"
EDITS = "/androidpublisher/v3/applications/com.ilieinc.harborlauncher/edits"
RELEASE = {
    "name": "Harbor TV v1.0.5-rc2",
    "versionCodes": [VERSION],
    "status": "completed",
    "releaseNotes": [{
        "language": "en-US",
        "text": "Harbor comes to Android TV and Google TV. Sync your favorites and app grid between TVs. Select a missing app to open its Google Play page. Pick up where you left off with Continue watching. Connect Jellyfin or Seerr in Settings for more media options.",
    }],
}


def publish(call, bundle):
    edit = "/" + call("POST", "", json={})["id"]
    committed = False
    try:
        tracks = call("GET", edit + "/tracks").get("tracks", [])
        tv = next((t for t in tracks if t["track"] == TRACK), None)
        if tv is None:
            raise SystemExit("Android TV open testing (tv:beta) is absent. Check Android TV form factor and dedicated tracks in Play Console.")
        releases = tv.get("releases", [])
        if len(releases) > 1 or any(r.get("status") != "completed" for r in releases):
            raise SystemExit("Existing TV rollout or draft needs review.")
        if any(int(v) >= int(VERSION) for r in releases for v in r["versionCodes"]):
            raise SystemExit("An equal or newer TV release is already present.")
        print("Found Android TV open testing. Uploading signed TV bundle.")
        with bundle.open("rb") as stream:
            result = call("POST", edit + "/bundles?uploadType=media", upload=True,
                          headers={"Content-Type": "application/octet-stream"}, data=stream)
        if str(result["versionCode"]) != VERSION:
            raise SystemExit("Unexpected version code. Aborting edit.")
        path = edit + "/tracks/" + TRACK
        call("PUT", path, json={"track": TRACK, "releases": [RELEASE]})
        staged = call("GET", path)
        if staged["track"] != TRACK or not any(
            r.get("versionCodes") == [VERSION] and r.get("status") == "completed"
            for r in staged.get("releases", [])
        ):
            raise SystemExit("Could not verify staged release.")
        call("POST", edit + ":validate")
        call("POST", edit + ":commit")
        committed = True
        print(f"Play accepted {TRACK} version {VERSION} for publication.")
    finally:
        if not committed:
            call("DELETE", edit)


def main():
    credentials = service_account.Credentials.from_service_account_info(
        json.loads(os.environ.pop("PLAY_SA")),
        scopes=["https://www.googleapis.com/auth/androidpublisher"],
    )
    session = AuthorizedSession(credentials)

    def call(method, path, upload=False, **kwargs):
        url = HOST + ("/upload" if upload else "") + EDITS + path
        response = session.request(method, url, timeout=240, **kwargs)
        if not response.ok:
            if method == "DELETE":
                print("Play edit cleanup returned", response.status_code)
                return {}
            message = response.json().get("error", {}).get("message", "Request failed")
            raise SystemExit(f"Play {method} {path.split('/')[-1]} ({response.status_code}): {message}")
        return response.json() if response.content else {}

    publish(call, Path(sys.argv[1]))


if __name__ == "__main__":
    main()
