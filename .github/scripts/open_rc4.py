"""[Harbor] One Play edit for phone and TV open testing."""
import hashlib
import json
import os
from pathlib import Path

from google.auth.transport.requests import AuthorizedSession
from google.oauth2 import service_account

HOST = "https://androidpublisher.googleapis.com"
EDITS = "/androidpublisher/v3/applications/com.ilieinc.harborlauncher/edits"

# Previous code, new code, release name, signed file, release notes filename.
TARGETS = {
    "beta": ("1701000503", "1701000504", "v1.0.5-rc4", "Harbor-phone-v1.0.5-rc4.aab", "whatsnew-en-US"),
    "tv:beta": ("1601000503", "1801000504", "Harbor TV v1.0.5-rc4", "Harbor-tv-v1.0.5-rc4.aab", "tv-en-US"),
}


def read_tracks(call, edit):
    tracks = call("GET", edit + "/tracks").get("tracks", [])
    return {t["track"]: t.get("releases", []) for t in tracks}


def release_matches(releases, code):
    return len(releases) == 1 and releases[0].get("versionCodes") == [code] and releases[0].get("status") == "completed"


def check_previous(tracks):
    for name, (previous, *_) in TARGETS.items():
        if not release_matches(tracks.get(name, []), previous):
            raise SystemExit(f"Unexpected prior version or rollout on {name}. No changes submitted.")


def publish(call, inspect_only):
    edit = "/" + call("POST", "", json={})["id"]
    committed = False
    try:
        before = read_tracks(call, edit)
        for track, releases in before.items():
            if track in TARGETS or releases:
                print("Play track", track, [(r.get("status"),r.get("versionCodes")) for r in releases])
        if inspect_only:
            return
        check_previous(before)
        for track, (_, code, name, file, note_file) in TARGETS.items():
            notes = (Path("play/whatsnew/1.0.5") / note_file).read_text().strip()
            if not 0 < len(notes) <= 500:
                raise SystemExit("Check release notes.")
            with open(file, "rb") as stream:
                digest = hashlib.file_digest(stream, "sha256").hexdigest()
                if digest != DIGESTS[track]:
                    raise SystemExit(f"Unrecognized {track} bundle")
                stream.seek(0)
                result = call("POST", edit + "/bundles?uploadType=media", upload=True,
                              headers={"Content-Type":"application/octet-stream"}, data=stream)
            if str(result["versionCode"]) != code or result.get("sha256") != digest:
                raise SystemExit(f"Unexpected Play bundle on {track}")
            print("Uploaded", track, code, digest)
            release = {"name":name, "status":"completed", "versionCodes":[code],
                       "releaseNotes":[{"language":"en-US", "text":notes}]}
            call("PUT", edit + "/tracks/" + track, json={"track":track, "releases":[release]})
        def verify(snapshot):
            for track, (_, code, name, *_) in TARGETS.items():
                if not release_matches(snapshot.get(track, []), code) or snapshot[track][0]["name"] != name:
                    raise SystemExit(f"Check {track} release")
            for track in set(before) | set(snapshot):
                if track not in TARGETS and before.get(track) != snapshot.get(track):
                    raise SystemExit("Another track changed, please check.")
        verify(read_tracks(call, edit))
        call("POST", edit + ":validate")
        call("POST", edit + ":commit?changesInReviewBehavior=ERROR_IF_IN_REVIEW")
        committed = True
        print("Google Play accepted both open testing releases.")
    finally:
        if not committed:
            call("DELETE", edit)
    readback = "/" + call("POST", "", json={})["id"]
    try:
        verify(read_tracks(call, readback))
        print("Confirmed beta 1701000504 and tv:beta 1801000504. Other tracks unchanged.")
    finally:
        call("DELETE", readback)


DIGESTS = {
    "beta": "d884df0874efc104d4ebe3aa4d0f3529996e8394ebab854cc0d8ebf29b3fd43d",
    "tv:beta": "e8112fb8a47cf8cc3b43e46d471594f34102b34efa4b63efca8af73938f107db"
}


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

    publish(call, inspect_only=os.getenv("MODE") != "submit-rc4")


if __name__ == "__main__":
    main()
