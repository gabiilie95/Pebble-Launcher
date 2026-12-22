"""[Harbor] Check phone and TV releases, listing assets and distribution."""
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

def lifecycle():
    for track in ("tv:beta",):
        data = request("GET", "/tracks/" + track + "/releases", optional=True)
        if data is None:
            print("Lifecycle unavailable", track)
            continue
        states = [(r.get("releaseLifecycleState","").removeprefix("RELEASE_LIFECYCLE_STATE_"),
                   [a.get("versionCode") for a in r.get("activeArtifacts",[])]) for r in data.get("releases",[])]
        print("Lifecycle",track,states)

def inspect():
    lifecycle()
    edit = "/edits/" + request("POST", "/edits", json={})["id"]
    try:
        tracks = read_tracks(edit)
        for track, releases in tracks.items():
            if track in TRACKS or releases:
                print("Play track",track,[(r.get("status"),r.get("versionCodes")) for r in releases])
        markets = {}
        for track in ("beta", "production"):
            countries = request("GET", edit + "/countryAvailability/" + track)
            codes = sorted({c["countryCode"] for c in countries.get("countries", [])})
            markets[track] = (codes, countries.get("restOfWorld", False))
            print("Markets", track, len(codes), "rest of world", markets[track][1])
            if track == "beta":
                if len(codes) != 127 or not all(c.isalpha() and len(c) == 2 for c in codes):
                    raise SystemExit("Check mobile markets before matching production.")
                Path("phone-open-testing-markets.txt").write_text("\n".join(codes)+"\n")
        print("Production matches phone open test:", markets["beta"] == markets["production"])
        bundles = request("GET", edit + "/bundles").get("bundles", [])
        phone = any(str(b.get("versionCode")) == "1701000599" and b.get("sha256") == "cf15e5f2a6a13485e237cae3d0248d51885dafdbf739e125d0eed2528e6b15e9" for b in bundles)
        print("Verified phone 1.0.5 bundle:", phone)
        if phone and not tracks.get("production"):
            # Only validate access. Never publish this edit or interrupt active review.
            release = {"name":"1.0.5", "status":"completed", "versionCodes":["1701000599"]}
            if request("PUT", edit + "/tracks/production", optional=True, json={"track":"production", "releases":[release]}) is not None:
                result = request("POST", edit + ":validate", optional=True)
                print("Production validation succeeded:", result is not None)
    finally:
        request("DELETE", edit)
        print("Inspection edit discarded.")

if __name__ == "__main__":
    credentials = service_account.Credentials.from_service_account_info(
        json.loads(os.environ.pop("PLAY_SA")),
        scopes=["https://www.googleapis.com/auth/androidpublisher"],
    )
    session = AuthorizedSession(credentials)
    inspect()
