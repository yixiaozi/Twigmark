#!/usr/bin/env python3
"""Simulate the desktop TwigmarkAuthClient login + file sync against the auth API.

Mirrors the HTTP contract used by
docear_plugin_core/.../auth/TwigmarkAuthClient.java
without needing a full Swing desktop build.
"""

from __future__ import annotations

import json
import os
import sys
import urllib.error
import urllib.request

API = os.environ.get("TWIGMARK_API_BASE", "http://127.0.0.1:7730").rstrip("/")
USER = os.environ.get("TWIGMARK_E2E_USER", "desktop_cli_user")
EMAIL = os.environ.get("TWIGMARK_E2E_EMAIL", "desktop_cli@example.com")
PASS = os.environ.get("TWIGMARK_E2E_PASS", "DesktopPass1!")


def call(method: str, path: str, body: bytes | None = None, token: str | None = None, content_type: str | None = None):
    req = urllib.request.Request(API + path, data=body, method=method)
    req.add_header("Accept", "application/json, application/octet-stream, */*")
    if token:
        req.add_header("Authorization", "Bearer " + token)
    if body is not None:
        req.add_header("Content-Type", content_type or "application/octet-stream")
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            return resp.status, resp.read()
    except urllib.error.HTTPError as exc:
        return exc.code, exc.read()


def main() -> int:
    print("API", API)
    # Ensure user exists (register may already exist)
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

    mm = b'<map version="freeplane 1.3.0"><node TEXT="desktop sync"/></map>\n'
    status, raw = call(
        "PUT",
        "/api/files/desktop-sync.mm",
        mm,
        token=token,
        content_type="application/x-freemind",
    )
    print("upload", status, raw.decode())
    if status >= 400:
        return 1

    status, raw = call("GET", "/api/files/desktop-sync.mm", token=token)
    print("download", status, "bytes", len(raw))
    if status >= 400 or raw != mm:
        print("mismatch or error", file=sys.stderr)
        return 1

    status, raw = call("GET", "/api/files", token=token)
    print("list", status, raw.decode())
    print("DESKTOP_CLIENT_PROTOCOL_OK")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
