#!/usr/bin/env python3
"""Persist a regenerated roadmap ZIP on the same-repository PR branch and dispatch exact-head CI."""
from __future__ import annotations

import base64
import hashlib
import json
import os
import sys
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path


def api(method: str, path: str, token: str, payload: dict | None = None) -> dict:
    body = None if payload is None else json.dumps(payload, separators=(",", ":")).encode()
    request = urllib.request.Request(
        "https://api.github.com" + path,
        data=body,
        method=method,
        headers={
            "Accept": "application/vnd.github+json",
            "Authorization": f"Bearer {token}",
            "X-GitHub-Api-Version": "2022-11-28",
            "Content-Type": "application/json",
        },
    )
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            raw = response.read()
            return json.loads(raw) if raw else {}
    except urllib.error.HTTPError as exc:
        detail = exc.read().decode("utf-8", "replace")[:1000]
        raise SystemExit(f"GitHub API {method} {path} failed ({exc.code}): {detail}") from exc


def main() -> None:
    token = os.environ.get("GITHUB_TOKEN", "")
    repository = os.environ.get("GITHUB_REPOSITORY", "")
    branch = os.environ.get("PR_HEAD_REF", "")
    archive = Path("roadmap-scaffold.zip")
    if not token or not repository or not branch or not archive.is_file():
        raise SystemExit("missing GitHub token, repository, PR branch or rebuilt ZIP")
    owner, name = repository.split("/", 1)
    ref_path = f"/repos/{owner}/{name}/git/ref/heads/{urllib.parse.quote(branch, safe='/')}"
    update_ref_path = f"/repos/{owner}/{name}/git/refs/heads/{urllib.parse.quote(branch, safe='/')}"
    ref = api("GET", ref_path, token)
    parent_sha = ref["object"]["sha"]
    parent = api("GET", f"/repos/{owner}/{name}/git/commits/{parent_sha}", token)
    data = archive.read_bytes()
    existing_tree = api("GET", f"/repos/{owner}/{name}/git/trees/{parent['tree']['sha']}?recursive=1", token)
    current = next((item for item in existing_tree.get("tree", []) if item.get("path") == "roadmap-scaffold.zip"), None)
    expected_blob_sha = hashlib.sha1(b"blob " + str(len(data)).encode() + b"\0" + data).hexdigest()
    if current and current.get("sha") == expected_blob_sha:
        print("PASS: roadmap ZIP already matches the PR branch")
        return
    blob = api("POST", f"/repos/{owner}/{name}/git/blobs", token, {
        "content": base64.b64encode(data).decode("ascii"),
        "encoding": "base64",
    })
    tree = api("POST", f"/repos/{owner}/{name}/git/trees", token, {
        "base_tree": parent["tree"]["sha"],
        "tree": [{
            "path": "roadmap-scaffold.zip",
            "mode": "100644",
            "type": "blob",
            "sha": blob["sha"],
        }],
    })
    commit = api("POST", f"/repos/{owner}/{name}/git/commits", token, {
        "message": "chore(roadmap): synchronize populated roadmap ZIP",
        "tree": tree["sha"],
        "parents": [parent_sha],
    })
    api("PATCH", update_ref_path, token, {"sha": commit["sha"], "force": False})
    print(f"UPDATED: roadmap ZIP synchronized on {branch} at {commit['sha']}")
    # GITHUB_TOKEN pushes do not start pull_request workflows. Explicitly dispatch
    # a full run against the new branch head so its exact SHA receives fresh checks.
    api("POST", f"/repos/{owner}/{name}/actions/workflows/webpack.yml/dispatches", token, {
        "ref": branch,
        "inputs": {"run_android_instrumentation": True},
    })
    print("DISPATCHED: exact-head CI with full Android API 36 instrumentation")


if __name__ == "__main__":
    main()
