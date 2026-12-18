"""[Harbor] One-off Android TV open test. Never fall back to mobile tracks."""
import json
import os
import sys
from pathlib import Path

from google.auth.transport.requests import AuthorizedSession
from google.oauth2 import service_account

TRACK = "tv:beta"
HOST = "https://androidpublisher.googleapis.com"
EDITS = "/androidpublisher/v3/applications/com.ilieinc.harborlauncher/edits"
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


    edit = "/" + call("POST", "", json={})["id"]
    try:
        tracks = call("GET", edit + "/tracks").get("tracks", [])
        print("TV tracks:", [t["track"] for t in tracks if t["track"].startswith("tv:")])
        tv = call("GET", edit + "/tracks/" + TRACK)
        print("Track:", tv["track"], [(r.get("status"),r.get("versionCodes")) for r in tv.get("releases",[])])
    finally:
        call("DELETE", edit)


if __name__ == "__main__":
    main()
