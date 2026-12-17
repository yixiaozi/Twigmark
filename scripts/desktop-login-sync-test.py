#!/usr/bin/env python3
"""Simulate TwigmarkAuthClient login + full-tree push/pull against the auth API.

Mirrors the HTTP contract used by
docear_plugin_core/.../auth/TwigmarkAuthClient.java
without needing a full Swing desktop build.
"""

from __future__ import annotations

import json
import os
import shutil
import sys
import tempfile
import urllib.error
import urllib.parse
import urllib.request

API = os.environ.get("TWIGMARK_API_BASE", "http://127.0.0.1:7730").rstrip("/")
USER = os.environ.get("TWIGMARK_E2E_USER", "uitest_user1")
EMAIL = os.environ.get("TWIGMARK_E2E_EMAIL", "uitest@example.com")
PASS = os.environ.get("TWIGMARK_E2E_PASS", "UiTestPass1")

SKIP_DIRS = {".git", ".svn", ".hg", ".jj", "_data", ".data", ".Twigmark", "__MACOSX", "__pycache__"}
SKIP_FILE_SUFFIXES = (
    ".tmp", ".temp", ".part", ".crdownload", ".partial", ".download",
    ".swp", ".swo", ".swn", ".asd", ".wbk", ".xlk", ".laccdb", ".ldb", ".orig", ".rej",
)
SKIP_FILE_NAMES = {".ds_store", "thumbs.db", "ehthumbs.db", "ehthumbs_vista.db", "desktop.ini"}


def call(method: str, path: str, body: bytes | None = None, token: str | None = None, content_type: str | None = None):
    req = urllib.request.Request(API + path, data=body, method=method)
    req.add_header("Accept", "application/json, application/octet-stream, */*")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    if body is not None:
        req.add_header("Content-Type", content_type or "application/octet-stream")
    try:
        with urllib.request.urlopen(req, timeout=60) as resp:
            return resp.status, resp.read()
    except urllib.error.HTTPError as exc:
        return exc.code, exc.read()


def encode_path(rel: str) -> str:
    return "/".join(urllib.parse.quote(part, safe="") for part in rel.split("/"))


def should_skip_file(name: str) -> bool:
    lower = name.lower()
    if not name or lower in SKIP_FILE_NAMES or name.endswith("~"):
        return True
    if name.startswith("~$") or name.startswith("._") or name.startswith(".~lock."):
        return True
    return any(lower.endswith(suf) for suf in SKIP_FILE_SUFFIXES)


def collect_files(root: str) -> list[str]:
    out: list[str] = []
    for dirpath, dirnames, filenames in os.walk(root):
        dirnames[:] = [d for d in dirnames if d not in SKIP_DIRS and not d.startswith(".")]
        for name in filenames:
            if should_skip_file(name):
                continue
            full = os.path.join(dirpath, name)
            if not os.path.isfile(full):
                continue
            rel = os.path.relpath(full, root).replace(os.sep, "/")
            out.append(rel)
    return sorted(out)


def push_tree(token: str, root: str) -> int:
    count = 0
    for rel in collect_files(root):
        with open(os.path.join(root, rel), "rb") as fh:
            data = fh.read()
        status, raw = call("PUT", "/api/files/" + encode_path(rel), data, token=token)
        if status >= 400:
            raise RuntimeError(f"upload failed {rel}: {status} {raw[:200]!r}")
        count += 1
    return count


def pull_tree(token: str, root: str) -> int:
    os.makedirs(root, exist_ok=True)
    status, raw = call("GET", "/api/files", token=token)
    if status >= 400:
        raise RuntimeError(f"list failed: {status} {raw[:200]!r}")
    files = json.loads(raw.decode()).get("files", [])
    count = 0
    for item in files:
        rel = item["path"]
        status, data = call("GET", "/api/files/" + encode_path(rel), token=token)
        if status >= 400:
            raise RuntimeError(f"download failed {rel}: {status}")
        target = os.path.join(root, *rel.split("/"))
        os.makedirs(os.path.dirname(target) or root, exist_ok=True)
        with open(target, "wb") as fh:
            fh.write(data)
        count += 1
    return count


def main() -> int:
    print("API", API, "USER", USER)

    status, raw = call(
        "POST",
        "/api/auth/register",
        json.dumps({"username": USER, "email": EMAIL, "password": PASS}).encode(),
        content_type="application/json",
    )
    print("register", status, raw.decode()[:200])

    status, raw = call(
        "POST",
        "/api/auth/login",
        json.dumps({"username": USER, "password": PASS}).encode(),
        content_type="application/json",
    )
    print("login", status, raw.decode()[:300])
    if status >= 400:
        return 1
    token = json.loads(raw.decode())["token"]

    status, raw = call("GET", "/api/auth/me", token=token)
    print("me", status, raw.decode())
    if status >= 400:
        return 1

    push_root = tempfile.mkdtemp(prefix="tm-push-")
    pull_root = tempfile.mkdtemp(prefix="tm-pull-")
    try:
        os.makedirs(os.path.join(push_root, "notes"), exist_ok=True)
        os.makedirs(os.path.join(push_root, "assets"), exist_ok=True)
        with open(os.path.join(push_root, "tree-probe.mm"), "w", encoding="utf-8") as fh:
            fh.write('<map version="freeplane 1.3.0"><node TEXT="tree probe"/></map>\n')
        with open(os.path.join(push_root, "notes", "hello.md"), "w", encoding="utf-8") as fh:
            fh.write("# tree sync hello\n")
        with open(os.path.join(push_root, "assets", "tiny.png"), "wb") as fh:
            fh.write(b"\x89PNG\r\n\x1a\n\x00TREE")
        with open(os.path.join(push_root, "notes", "ref.txt"), "w", encoding="utf-8") as fh:
            fh.write("linked attachment\n")
        # junk that must be skipped
        with open(os.path.join(push_root, "notes", "draft.tmp"), "w", encoding="utf-8") as fh:
            fh.write("skip me")

        pushed = push_tree(token, push_root)
        print("pushTree", pushed)
        if pushed < 4:
            print("expected at least 4 files pushed", file=sys.stderr)
            return 1

        pulled = pull_tree(token, pull_root)
        print("pullTree", pulled)
        for rel in ("tree-probe.mm", "notes/hello.md", "assets/tiny.png", "notes/ref.txt"):
            src = os.path.join(push_root, rel)
            dst = os.path.join(pull_root, rel)
            with open(src, "rb") as a, open(dst, "rb") as b:
                if a.read() != b.read():
                    print("mismatch", rel, file=sys.stderr)
                    return 1
        if os.path.exists(os.path.join(pull_root, "notes", "draft.tmp")):
            print("tmp file should not sync", file=sys.stderr)
            return 1

        print("DESKTOP_CLIENT_TREE_PROTOCOL_OK")
        return 0
    finally:
        shutil.rmtree(push_root, ignore_errors=True)
        shutil.rmtree(pull_root, ignore_errors=True)


if __name__ == "__main__":
    raise SystemExit(main())
