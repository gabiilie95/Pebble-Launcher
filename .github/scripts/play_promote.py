"""[Harbor] Copy a release from Play's internal testing track to open testing (the "beta" track).

Used by the "promote" job of harbor.yml. Production is never touched: Gabriel promotes to production himself.
Env: PLAY_SA (service account JSON), PROMOTE_TAG (release name, e.g. v1.0.4-rc5).
"""
import json
import os
import sys

from google.auth.transport.requests import AuthorizedSession
from google.oauth2 import service_account

PACKAGE = "com.ilieinc.harborlauncher"
EDITS = f"https://androidpublisher.googleapis.com/androidpublisher/v3/applications/{PACKAGE}/edits"
SOURCE_TRACK = "internal"
TARGET_TRACK = "beta"  # Play's API name for open testing.


def main() -> None:
    tag = os.environ["PROMOTE_TAG"].strip()
    creds = service_account.Credentials.from_service_account_info(
        json.loads(os.environ["PLAY_SA"]),
        scopes=["https://www.googleapis.com/auth/androidpublisher"],
    )
    session = AuthorizedSession(creds)

    def call(method: str, path: str, **kwargs) -> dict:
        response = session.request(method, EDITS + path, **kwargs)
        if not response.ok:
            print(f"::error::{method} edits{path} failed with {response.status_code}: {response.text}")
            sys.exit(1)
        return response.json() if response.content else {}

    edit = call("POST", "")["id"]
    releases = call("GET", f"/{edit}/tracks/{SOURCE_TRACK}").get("releases", [])
    release = next((r for r in releases if r.get("name") == tag), None)
    if release is None:
        names = ", ".join(r.get("name", "?") for r in releases) or "none"
        print(f"::error::{tag} is not on the {SOURCE_TRACK} track (it has: {names}).")
        sys.exit(1)

    promoted = {"name": tag, "versionCodes": release["versionCodes"], "status": "completed"}
    if release.get("releaseNotes"):
        promoted["releaseNotes"] = release["releaseNotes"]
    else:
        print("::warning::This release has no What's new text on internal testing; open testing gets none either.")
    call("PUT", f"/{edit}/tracks/{TARGET_TRACK}", json={"track": TARGET_TRACK, "releases": [promoted]})
    call("POST", f"/{edit}:commit")
    print(f"Promoted {tag} (versionCodes {', '.join(release['versionCodes'])}) from {SOURCE_TRACK} to open testing.")


if __name__ == "__main__":
    main()
