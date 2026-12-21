"""[Harbor] One-off Android TV open test. Never fall back to mobile tracks."""
import json
import os

from google.auth.transport.requests import AuthorizedSession
from google.oauth2 import service_account

TRACK = "tv:beta"
VERSION = "1601000503"
HOST = "https://androidpublisher.googleapis.com"
EDITS = "/androidpublisher/v3/applications/com.ilieinc.harborlauncher/edits"


def publish(call):
    edit = "/" + call("POST", "", json={})["id"]
    committed = False
    try:
        tracks = call("GET", edit + "/tracks").get("tracks", [])
        tv = next((t for t in tracks if t["track"] == TRACK), None)
        if tv is None:
            print("TV tracks:", [t["track"] for t in tracks if "tv" in t["track"].lower()])
            raise SystemExit("Android TV open testing missing from Play API.")
        releases = tv.get("releases", [])
        if (len(releases) != 1 or releases[0].get("status") != "completed"
                or releases[0].get("versionCodes") != [VERSION]
                or releases[0].get("name") != "Harbor TV v1.0.5-rc3"):
            print("TV release versions and status:", [(r.get("versionCodes"), r.get("status")) for r in releases])
            raise SystemExit("Unexpected TV release, stopping.")
        print("Verified existing TV-only release:", TRACK, VERSION)
        path = edit + "/tracks/" + TRACK
        call("POST", edit + ":validate")
        call("PUT", path, json=tv)
        if call("GET", path) != tv:
            raise SystemExit("Unexpected change to TV track. Aborting.")
        call("POST", edit + ":validate")
        call("POST", edit + ":commit?changesInReviewBehavior=ERROR_IF_IN_REVIEW")
        committed = True
        print("Play accepted the TV open testing edit for", VERSION)
    finally:
        if not committed:
            call("DELETE", edit)


def main():
    credentials = service_account.Credentials.from_service_account_info(
        json.loads(os.environ.pop("PLAY_SA")),
        scopes=["https://www.googleapis.com/auth/androidpublisher"],
    )
    session = AuthorizedSession(credentials)

    def call(method, path, **kwargs):
        url = HOST + EDITS + path
        response = session.request(method, url, timeout=240, **kwargs)
        if not response.ok:
            if method == "DELETE":
                print("Play edit cleanup returned", response.status_code)
                return {}
            message = response.json().get("error", {}).get("message", "Request failed")
            raise SystemExit(f"Play {method} {path.split('/')[-1]} ({response.status_code}): {message}")
        return response.json() if response.content else {}

    publish(call)


if __name__ == "__main__":
    main()
