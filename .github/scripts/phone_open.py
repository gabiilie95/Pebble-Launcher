"""One-off Harbor phone open test. Only the mobile beta track may be changed."""
import json
import os
from pathlib import Path

from google.auth.transport.requests import AuthorizedSession
from google.oauth2 import service_account

HOST = "https://androidpublisher.googleapis.com"
EDITS = "/androidpublisher/v3/applications/com.ilieinc.harborlauncher/edits"
CODE = "1701000503"
NAME = "v1.0.5-rc3"
TRACK = "/tracks/beta"


def publish(call, aab):
    notes = Path("play/whatsnew/1.0.5/whatsnew-en-US").read_text().strip()
    if not 0 < len(notes) <= 500:
        raise SystemExit("Check release notes.")
    release = {"name": NAME, "status": "completed", "versionCodes": [CODE],
               "releaseNotes": [{"language": "en-US", "text": notes}]}

    def current(edit):
        info = call("GET", edit + TRACK)
        if info["track"] != "beta":
            raise SystemExit("Unexpected track.")
        return info.get("releases", [])

    def released(releases):
        return len(releases) == 1 and all(releases[0].get(k) == release[k]
                                          for k in ("name", "status", "versionCodes"))

    edit = "/" + call("POST", "", json={})["id"]
    committed = False
    try:
        old = current(edit)
        if released(old):
            print(f"Confirmed {NAME} ({CODE}) already on open testing.")
            return
        if len(old) > 1 or any(r.get("status") != "completed" for r in old):
            raise SystemExit("Existing open test has an active rollout or draft.")
        if any(int(v) >= int(CODE) for r in old for v in r["versionCodes"]):
            raise SystemExit("Existing open test has an equal or newer build.")
        print("Previous open testing versions:", [r["versionCodes"] for r in old])
        with aab.open("rb") as stream:
            result = call("POST", edit + "/bundles?uploadType=media", upload=True,
                          headers={"Content-Type": "application/octet-stream"}, data=stream)
        if str(result["versionCode"]) != CODE:
            raise SystemExit("Unexpected phone version code.")
        call("PUT", edit + TRACK, json={"track": "beta", "releases": [release]})
        if not released(current(edit)):
            raise SystemExit("Incorrect staged release.")
        call("POST", edit + ":validate")
        call("POST", edit + ":commit")
        committed = True
        print(f"Play accepted {NAME} ({CODE}) for phone open testing.")
    finally:
        if not committed:
            call("DELETE", edit)

    verify = "/" + call("POST", "", json={})["id"]
    try:
        if not released(current(verify)):
            raise SystemExit("Committed but open test readback needs checking.")
        print(f"Confirmed {NAME} ({CODE}) on beta, status completed.")
    finally:
        call("DELETE", verify)


def main():
    credentials = service_account.Credentials.from_service_account_info(
        json.loads(os.environ.pop("PLAY_SA")),
        scopes=["https://www.googleapis.com/auth/androidpublisher"],
    )
    session = AuthorizedSession(credentials)

    def call(method, path, upload=False, **kwargs):
        url = HOST + ("/upload" if upload else "") + EDITS + path
        response = session.request(method, url, timeout=300, **kwargs)
        if not response.ok:
            if method == "DELETE":
                print("Edit cleanup returned", response.status_code)
                return {}
            message = response.json().get("error", {}).get("message", "Request failed")
            raise SystemExit(f"Play {method} {path.split('/')[-1]} ({response.status_code}): {message}")
        return response.json() if response.content else {}

    publish(call, Path("Harbor-v1.0.5-rc3-play.aab"))


if __name__ == "__main__":
    main()
