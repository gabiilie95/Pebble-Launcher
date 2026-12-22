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
            return {}
        raise SystemExit(f"Play {method} {path.split('/')[-1]} ({response.status_code}): {message}")
    return response.json() if response.content else {}

def read_tracks(edit):
    tracks = request("GET", edit + "/tracks").get("tracks", [])
    return {t["track"]: t.get("releases", []) for t in tracks}

def lifecycle():
    for track in TRACKS:
        data = request("GET", "/tracks/" + track + "/releases", optional=True)
        states = [(r.get("releaseLifecycleState","").removeprefix("RELEASE_LIFECYCLE_STATE_"),
                   [a.get("versionCode") for a in r.get("activeArtifacts",[])]) for r in data.get("releases",[])]
        print("Lifecycle",track,states)

def inspect():
    lifecycle()
    edit = "/edits/" + request("POST", "/edits", json={})["id"]
    try:
        for track, releases in read_tracks(edit).items():
            if track in TRACKS or releases:
                print("Play track",track,[(r.get("status"),r.get("versionCodes")) for r in releases])
        for track in TRACKS:
            countries = request("GET", edit + "/countryAvailability/" + track, optional=True)
            if countries:
                print("Countries",track,len(countries.get("countries",[])), "US", any(c.get("countryCode")=="US" for c in countries.get("countries",[])))
        for kind in ("phoneScreenshots","tvScreenshots","tvBanner"):
            data = request("GET", edit + "/listings/en-US/" + kind, optional=True)
            print("Listing",kind,len(data.get("images",[])))
    finally:
        request("DELETE", edit, optional=True)

def validate_production_access():
    # Never commit this edit. Check first-release eligibility with the current phone release.
    edit = "/edits/" + request("POST", "/edits", json={})["id"]
    try:
        tracks = read_tracks(edit)
        if tracks.get("production") or tracks.get("tv:production"):
            raise SystemExit("Production has changed.")
        phone, = tracks["beta"]
        if phone.get("versionCodes") != ["1701000504"]:
            raise SystemExit("Phone open test has changed.")
        regions = request("GET", edit + "/countryAvailability/production")
        print("Production countries", len(regions.get("countries",[])), "rest of world", regions.get("restOfWorld",False))
        for status in ("completed","draft"):
            print("Preflight",status)
            response = request("PUT", edit + "/tracks/production", optional=True,
                               json={"track":"production","releases":[dict(phone,status=status)]})
            if response:
                print("Accepted for validation",status)
                request("POST", edit + ":validate", optional=True)
    finally:
        request("DELETE", edit)
        print("Preflight edit deleted. No release committed.")

if __name__ == "__main__":
    credentials = service_account.Credentials.from_service_account_info(
        json.loads(os.environ.pop("PLAY_SA")),
        scopes=["https://www.googleapis.com/auth/androidpublisher"],
    )
    session = AuthorizedSession(credentials)
    validate_production_access()
