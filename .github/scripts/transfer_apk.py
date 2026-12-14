#!/usr/bin/env python3
"""CI helper: transfer a built file (APK) out of GitHub Actions.

The sandbox that consumes CI results can only reach api.github.com
(no objects.githubusercontent.com, no azure blob storage where logs and
artifacts live). This script chunks the file into base64 comments of an
issue labelled `zephyr-apk-transfer`; the local side downloads the issue,
re-assembles the file and deletes the issue via GraphQL deleteIssue.

Usage:
  transfer_apk.py <file> <run_id>            # success path (APK)
  transfer_apk.py --failure <file> <run_id>  # failure path (build log tail)
"""

import base64
import hashlib
import json
import os
import sys
import time
import urllib.error
import urllib.request

LABEL = "zephyr-apk-transfer"
CHUNK = 60000  # comment body limit is 65536 chars


def api(token, method, path, payload=None):
    data = json.dumps(payload).encode() if payload is not None else None
    req = urllib.request.Request(
        "https://api.github.com" + path,
        data=data,
        method=method,
        headers={
            "Authorization": "Bearer " + token,
            "Accept": "application/vnd.github+json",
            "User-Agent": "zephyr-ci",
            "X-GitHub-Api-Version": "2022-11-28",
        },
    )
    with urllib.request.urlopen(req, timeout=60) as resp:
        body = resp.read().decode()
        return json.loads(body) if body else {}


def ensure_label(token, repo):
    try:
        api(token, "POST", f"/repos/{repo}/labels", {
            "name": LABEL,
            "color": "0e8a16",
            "description": "Temporary APK/log transfer channel",
        })
    except urllib.error.HTTPError as e:
        if e.code not in (422,):  # already exists
            print(f"label create: {e}", file=sys.stderr)


def main():
    args = sys.argv[1:]
    failure = False
    if args and args[0] == "--failure":
        failure = True
        args = args[1:]
    if len(args) != 2:
        print(__doc__)
        sys.exit(2)
    path, run_id = args[0], args[1]

    token = os.environ["GITHUB_TOKEN"]
    repo = os.environ["GITHUB_REPOSITORY"]

    with open(path, "rb") as fh:
        data = fh.read()
    sha = hashlib.sha256(data).hexdigest()
    b64 = base64.b64encode(data).decode("ascii")
    chunks = [b64[i:i + CHUNK] for i in range(0, len(b64), CHUNK)]

    ensure_label(token, repo)

    kind = "FAILURE-LOG" if failure else "APK"
    issue = api(token, "POST", f"/repos/{repo}/issues", {
        "title": f"[{kind} transfer] run={run_id} file={os.path.basename(path)} "
                 f"size={len(data)} sha256={sha} chunks={len(chunks)}",
        "labels": [LABEL],
        "body": f"Temporary transfer channel. kind={kind}\n"
                f"file={os.path.basename(path)}\nsize={len(data)}\n"
                f"sha256={sha}\nchunks={len(chunks)}\nrun={run_id}\n"
                "Deleted automatically after download.",
    })
    issue_number = issue["number"]
    print(f"created issue #{issue_number} with {len(chunks)} chunks")

    for i, chunk in enumerate(chunks):
        body = f"### chunk {i + 1}/{len(chunks)}\n{chunk}"
        for attempt in range(6):
            try:
                api(token, "POST", f"/repos/{repo}/issues/{issue_number}/comments",
                    {"body": body})
                break
            except urllib.error.HTTPError as e:
                wait = min(60, 5 * (attempt + 1))
                print(f"chunk {i + 1} attempt {attempt + 1} failed: {e}; retry in {wait}s",
                      file=sys.stderr)
                time.sleep(wait)
        else:
            print(f"FATAL: chunk {i + 1} failed after retries", file=sys.stderr)
            sys.exit(1)
        if (i + 1) % 50 == 0 or i + 1 == len(chunks):
            print(f"posted {i + 1}/{len(chunks)}")
        time.sleep(0.12)

    print(f"DONE kind={kind} sha256={sha} issue_number={issue_number} chunks={len(chunks)}")


if __name__ == "__main__":
    main()
