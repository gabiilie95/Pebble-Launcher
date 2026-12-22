"""[Harbor] Prepare the verified phone production release."""
import hashlib
import os
import json
from pathlib import Path
from google.auth.transport.requests import AuthorizedSession
from google.oauth2 import service_account

HOST = "https://androidpublisher.googleapis.com"
APP = "/androidpublisher/v3/applications/com.ilieinc.harborlauncher"
TRACKS = ("production", "beta", "tv:beta", "tv:production")

def request(method, path, upload=False, optional=False, **kwargs):
    url = HOST + ("/upload" if upload else "") + APP + path
    response = session.request(method, url, timeout=300, **kwargs)
    if not response.ok:
        message = response.json().get("error", {}).get("message", "Request failed")[:350]
        if optional:
            print("Optional", method, path.split("/")[-1], response.status_code, message)
            return None
        raise SystemExit(f"Play {method} {path.split('/')[-1]} ({response.status_code}): {message}")
    return response.json() if response.content else {}

def read_tracks(edit):
    tracks = request("GET", edit + "/tracks").get("tracks", [])
    return {t["track"]: t.get("releases", []) for t in tracks}

PHONE = "1701000599"
DIGEST = "cf15e5f2a6a13485e237cae3d0248d51885dafdbf739e125d0eed2528e6b15e9"
MARKETS = "3e0c45f2edc0f565b57313c293620af48cd3747fc3c3a28f6e276b84f31c5e7d"

def countries(edit, track):
    data = request("GET", edit + "/countryAvailability/" + track)
    codes = sorted({c["countryCode"] for c in data.get("countries", [])})
    if data.get("restOfWorld", False):
        raise SystemExit("Unexpected rest-of-world setting")
    print("Countries", track, len(codes))
    return codes

def check_markets(edit):
    beta = countries(edit, "beta")
    prod = countries(edit, "production")
    if len(beta) != 127 or hashlib.sha256(("\n".join(beta)+"\n").encode()).hexdigest() != MARKETS:
        raise SystemExit("Open testing markets changed")
    if prod and prod != beta:
        raise SystemExit("Unexpected production markets")
    return "completed" if prod == beta else "draft"

def verify(edit, before, release):
    if check_markets(edit) != release["status"]:
        raise SystemExit("Recheck country targeting")
    tracks = read_tracks(edit)
    for name in set(before) | set(tracks):
        if name != "production" and before.get(name) != tracks.get(name):
            raise SystemExit("Other track changed")
    current = tracks.get("production", [])
    if len(current) != 1 or any(current[0].get(k) != v for k,v in release.items()):
        raise SystemExit("Unexpected release on production")

def prepare():
    edit = "/edits/" + request("POST", "/edits", json={})["id"]
    committed = False
    try:
        before = read_tracks(edit)
        old = before.get("production", [])
        if before.get("tv:production"):
            raise SystemExit("Production no longer empty. Inspect before changing.")
        status = check_markets(edit)
        bundles = request("GET", edit + "/bundles").get("bundles", [])
        if not any(str(b["versionCode"]) == PHONE and b.get("sha256") == DIGEST for b in bundles):
            raise SystemExit("Bundle mismatch")
        notes = Path("play/whatsnew/1.0.5/whatsnew-en-US").read_text().strip()
        if not 0 < len(notes) <= 500:
            raise SystemExit("Check notes")
        release = {"name":"1.0.5", "status":status, "versionCodes":[PHONE],
                   "releaseNotes":[{"language":"en-US", "text":notes}]}
        if old:
            expected = dict(release, status="draft")
            if len(old) != 1 or any(old[0].get(k) != v for k,v in expected.items()):
                raise SystemExit("Unexpected production release. No change.")
            if status == "draft":
                print("Confirmed existing draft. Waiting for 127 production countries.")
                return
        print("Phone production", PHONE, status)
        request("PUT", edit + "/tracks/production", json={"track":"production","releases":[release]})
        verify(edit, before, release)
        request("POST", edit + ":validate")
        print("Validated", status)
        request("POST", edit + ":commit?changesInReviewBehavior=ERROR_IF_IN_REVIEW")
        committed = True
        print("Committed phone", status)
    finally:
        if not committed:
            request("DELETE",edit,optional=True)
    readback = "/edits/" + request("POST", "/edits", json={})["id"]
    try:
        verify(readback, before, release)
        print("Confirmed phone", status, "and other tracks unchanged")
    finally:
        request("DELETE",readback,optional=True)

if __name__ == "__main__":
    credentials = service_account.Credentials.from_service_account_info(
        json.loads(os.environ.pop("PLAY_SA")),
        scopes=["https://www.googleapis.com/auth/androidpublisher"],
    )
    session = AuthorizedSession(credentials)
    prepare()
    for track in ("tv:beta", "production"):
        data = request("GET", "/tracks/" + track + "/releases", optional=True)
        if data is not None:
            print("Lifecycle",track,[(r.get("releaseLifecycleState"), [a.get("versionCode") for a in r.get("activeArtifacts",[])]) for r in data.get("releases",[])])
