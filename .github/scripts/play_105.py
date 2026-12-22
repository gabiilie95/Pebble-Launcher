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

# Release names and version codes must match the verified final bundles.
TARGETS = {
    "tv:beta": ("tv", "1801000599", "Harbor TV 1.0.5", "tv-en-US"),
    "production": ("phone", "1701000599", "1.0.5", "whatsnew-en-US"),
}
DIGESTS = {
    "tv": "f02e5d5c194774281bb23e7d15a1f62697e3bd843abb556fb6346cc18260ea08",
    "phone": "cf15e5f2a6a13485e237cae3d0248d51885dafdbf739e125d0eed2528e6b15e9"
}

def matches(releases, code):
    return len(releases) == 1 and releases[0].get("versionCodes") == [code] and releases[0].get("status") == "completed"

def verify_before(before):
    if before.get("production") or before.get("tv:production"):
        raise SystemExit("An existing production release requires inspection.")
    if not matches(before.get("beta", []), "1701000504") or not matches(before.get("tv:beta", []), "1801000504"):
        raise SystemExit("The prior releases have changed.")

def verify_after(before, after, targets):
    for track in set(before) | set(after) | set(targets):
        if track in targets:
            _, code, name, _ = TARGETS[track]
            if not matches(after.get(track, []), code) or after[track][0].get("name") != name:
                raise SystemExit(f"Unexpected state for {track}")
        elif before.get(track) != after.get(track):
            raise SystemExit(f"Unexpected change on {track}")

def prepare(track):
    platform, code, name, note_file = TARGETS[track]
    notes = (Path("play/whatsnew/1.0.5") / note_file).read_text().strip()
    file = Path(f"Harbor-{platform}-v1.0.5.aab")
    with file.open("rb") as stream:
        digest = hashlib.file_digest(stream, "sha256").hexdigest()
    if digest != DIGESTS[platform] or not 0 < len(notes) <= 500:
        raise SystemExit(f"Check {platform} bundle and notes")
    release = {"name": name, "status": "completed", "versionCodes": [code],
               "releaseNotes": [{"language": "en-US", "text": notes}]}
    return file, digest, release

def publish(targets, stage_phone=False):
    prepared = {t:prepare(t) for t in targets}
    if stage_phone:
        if list(targets) != ["tv:beta"]:
            raise ValueError("The phone bundle must be unassigned.")
        prepared["library"] = prepare("production")
    edit = "/edits/" + request("POST", "/edits", json={})["id"]
    committed = False
    try:
        before = read_tracks(edit)
        verify_before(before)
        for track, (file, digest, release) in prepared.items():
            with file.open("rb") as stream:
                bundle = request("POST", edit + "/bundles?uploadType=media", upload=True,
                                 headers={"Content-Type":"application/octet-stream"}, data=stream)
            if bundle.get("sha256") != digest or str(bundle["versionCode"]) != release["versionCodes"][0]:
                raise SystemExit(f"Wrong bundle for {track}")
            print("Uploaded",track,bundle["versionCode"],digest)
            if track == "library":
                print("Staged signed phone bundle for manual production selection. No track assignment.")
                continue
            request("PUT", edit + "/tracks/" + track, json={"track":track, "releases":[release]})
            print("Assigned",track,release["name"])
        verify_after(before, read_tracks(edit), targets)
        request("POST", edit + ":validate")
        print("Validated",list(targets))
        request("POST", edit + ":commit?changesInReviewBehavior=ERROR_IF_IN_REVIEW")
        committed = True
        print("Play committed",list(targets))
    finally:
        if not committed:
            request("DELETE",edit,optional=True)
    readback = "/edits/" + request("POST", "/edits", json={})["id"]
    try:
        verify_after(before, read_tracks(readback), targets)
        print("Verified release codes and unchanged other tracks.")
        if stage_phone:
            bundles = request("GET", readback + "/bundles").get("bundles", [])
            found = any(str(b.get("versionCode")) == "1701000599" and b.get("sha256")==DIGESTS["phone"] for b in bundles)
            print("Phone 1.0.5 found in Play bundle library:",found)
    finally:
        request("DELETE",readback,optional=True)
    lifecycle()

if __name__ == "__main__":
    credentials = service_account.Credentials.from_service_account_info(
        json.loads(os.environ.pop("PLAY_SA")),
        scopes=["https://www.googleapis.com/auth/androidpublisher"],
    )
    session = AuthorizedSession(credentials)
    if os.getenv("HARBOR_TARGETS") == "stage":
        publish(['tv:beta'], stage_phone=True)
    else:
        inspect()
