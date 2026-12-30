"""Paced upload to one existing Link draft. Never create, publish or replace a release."""
import argparse
import hashlib
import http.client
import json
import os
from pathlib import Path
import re
import subprocess
import time
from urllib.parse import quote

from cnb_mirror import GH, validate, version

CHUNK = 16 * 1024
DEFAULT_RATE = 256  # KiB/s, total for the single sequential sender


def copy_paced(data, send, kib, clock=time.monotonic, sleep=time.sleep):
    """Start with at most one chunk. Do not catch up in bursts after blocking."""
    if not 32 <= kib <= 1024:
        raise ValueError("Use 32 to 1024 KiB/s")
    rate = kib * 1024
    due = clock()
    for pos in range(0, len(data), CHUNK):
        wait = due - clock()
        if wait > 0:
            sleep(wait)
        chunk = data[pos:pos + CHUNK]
        due = clock() + len(chunk) / rate
        send(chunk)
    wait = due - clock()
    if wait > 0:
        sleep(wait)


def verify_slot(item, data):
    digest = "sha256:" + hashlib.sha256(data).hexdigest()
    if (item.get("state") != "uploaded" or item.get("size") != len(data)
            or item.get("digest") != digest):
        raise ValueError("An attachment is different or incomplete. Inspect the draft.")


def reconcile(draft, tag, release_id, target, files):
    if not (draft.get("draft") is True and draft.get("prerelease") is False
            and draft.get("tag_name") == tag and draft.get("id") == release_id
            and draft.get("target_commitish") == target):
        raise ValueError("Not the expected unpublished draft and commit")
    seen = set()
    for item in draft["assets"]:
        name = item["name"]
        if name in seen or name not in files:
            raise ValueError("Unrecognized attachment")
        verify_slot(item, files[name])
        seen.add(name)
    return sorted(set(files) - seen)


def stage(tag, release_id, target, files, fetch, upload):
    # Re-read before each create. If a write fails, stop. A subsequent
    # invocation may resume only after verifying everything already present.
    for _ in range(len(files) + 1):
        missing = reconcile(fetch(), tag, release_id, target, files)
        if not missing:
            return
        name = missing[0]
        response = upload(name, files[name])
        if response.get("name") != name:
            raise ValueError("Unexpected attachment receipt")
        verify_slot(response, files[name])
        print("Verified", name)
        if name in reconcile(fetch(), tag, release_id, target, files):
            raise ValueError("Upload not yet listed. Check draft before resuming.")
    raise ValueError("Draft changed during staging")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("tag")
    parser.add_argument("directory", type=Path)
    parser.add_argument("--kib", type=int, default=DEFAULT_RATE, choices=range(32, 1025), metavar="32..1024")
    parser.add_argument("--upload-to-draft", type=int, metavar="ID")
    parser.add_argument("--commit")
    args = parser.parse_args()
    version(args.tag)
    files = {f.name: f.read_bytes() for f in args.directory.iterdir() if f.is_file()}
    validate(args.tag, files)
    duration = sum(map(len, files.values())) / 1024 / args.kib
    print(f"{GH} · {args.tag} · {len(files)} files · serial {args.kib} KiB/s · at least {duration:.1f}s")
    rid = args.upload_to_draft
    if rid is None:
        print("Local validation only. No network requests.")
        return
    if rid < 1 or not re.fullmatch("[0-9a-f]{40}", args.commit or ""):
        parser.error("Draft uploads require a numeric ID and the full merge commit")
    if subprocess.check_output(["git","show",args.commit+":update.json"]) != files["update.json"]:
        raise ValueError("Manifest does not match release commit")
    token = os.getenv("GH_TOKEN") or subprocess.check_output(
        ["gh","auth","token","--hostname","github.com"], text=True).strip()
    endpoint = f"/repos/{GH}/releases/{rid}"
    def request(name=None, data=None):
        # Official fixed hosts only. No forwarding of authentication on redirect.
        conn = http.client.HTTPSConnection("api.github.com" if data is None else "uploads.github.com", timeout=60)
        try:
            path = endpoint if data is None else endpoint + "/assets?name=" + quote(name, safe="")
            conn.putrequest("GET" if data is None else "POST", path)
            conn.putheader("Authorization", "Bearer " + token)
            conn.putheader("User-Agent", "CozyTing-Link-draft-uploader")
            if data is not None:
                conn.putheader("Content-Length", str(len(data)))
                conn.putheader("Content-Type", "application/octet-stream")
            conn.endheaders()
            if data is not None:
                copy_paced(data, conn.send, args.kib)
            response = conn.getresponse()
            if response.status != (200 if data is None else 201):
                raise RuntimeError(f"GitHub HTTP {response.status}. Inspect the draft, no automatic write retry.")
            return json.loads(response.read(2 * 1024 * 1024))
        finally:
            conn.close()
    stage(args.tag, rid, args.commit, files, request, request)
    print("Draft complete. Nothing published.")


if __name__ == "__main__":
    main()
