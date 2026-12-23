#!/usr/bin/env python3
"""Twigmark account auth API — SQLite user store + session tokens + file sync.

Endpoints:
  POST /api/auth/register  {username, email, password}
  POST /api/auth/login     {username|email, password}  → {token, user}
  GET  /api/auth/me        Authorization: Bearer <token>
  POST /api/auth/logout    Authorization: Bearer <token>
  GET  /api/files          recursive list of all files (relative paths)
  GET  /api/files/<rel>    download any file by relative path (server authoritative)
  PUT  /api/files/<rel>    upload/replace any file (creates parent dirs)
  DELETE /api/files/<rel>  delete remote file
  GET  /api/sync/head      current commit (Git-like HEAD) plus live revision
  GET  /api/sync/history   recent commits
  GET  /api/sync/file-versions  versions of one path (?path=&limit=)
  GET  /api/sync/changes   files changed in one commit (?commit=)
  POST /api/sync/restore   {path, commitId} restore a file from that commit
  POST /api/account/password  {currentPassword, newPassword}
  GET  /api/sync/tree      paginated path→blob listing (?commit=&limit=&cursor=)
  POST /api/sync/blobs/check  {hashes:[...]} → {missing:[...]}
  PUT  /api/sync/blob/<sha256>  upload content-addressed blob
  GET  /api/sync/blob/<sha256>  download blob
  POST /api/sync/commits   create commit from entries (fast-forward)
  POST /api/sync/live      update changed paths only; bumps live revision, not the version
  POST /api/sync/checkpoint  freeze the live tree as one new version
  POST /mcp                 MCP JSON-RPC (Bearer tm_/tmk_ or Basic username:password)
  GET  /mcp                 endpoint description
  GET/POST /api/account/tokens    list or create an MCP token
  DELETE /api/account/tokens/<id>
  GET  /health

Legacy per-user tree: FILES_ROOT/<user_id>/ (materialized checkout).
Git-like store: BLOBS_ROOT/<hh>/<sha256> + sync_* tables (dedupe + history).
"""

from __future__ import annotations

import hashlib
import sys
import hmac
import json
import os
import re
import secrets
import sqlite3
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from typing import Any, Optional
from urllib.parse import unquote, urlparse

import mcp_gateway
import sync_store

HOST = os.environ.get("TWIGMARK_AUTH_HOST", "127.0.0.1")
PORT = int(os.environ.get("TWIGMARK_AUTH_PORT", "7730"))
DB_PATH = os.environ.get(
    "TWIGMARK_AUTH_DB",
    os.path.join(os.path.dirname(os.path.abspath(__file__)), "data", "users.db"),
)
FILES_ROOT = os.environ.get(
    "TWIGMARK_AUTH_FILES",
    os.path.join(os.path.dirname(os.path.abspath(__file__)), "data", "files"),
)
BLOBS_ROOT = os.environ.get(
    "TWIGMARK_AUTH_BLOBS",
    os.path.join(os.path.dirname(os.path.abspath(__file__)), "data", "blobs"),
)
CORS_ORIGINS = [
    o.strip()
    for o in os.environ.get(
        "TWIGMARK_AUTH_CORS",
        "https://twigmark.com,https://www.twigmark.com,http://127.0.0.1:8765,http://localhost:8765",
    ).split(",")
    if o.strip()
]
TOKEN_TTL_SECONDS = int(os.environ.get("TWIGMARK_AUTH_TOKEN_TTL", str(60 * 60 * 24 * 30)))
PBKDF2_ITERATIONS = int(os.environ.get("TWIGMARK_AUTH_PBKDF2_ITERS", "210000"))
MAX_FILE_BYTES = int(os.environ.get("TWIGMARK_AUTH_MAX_FILE_BYTES", str(100 * 1024 * 1024)))

USERNAME_RE = re.compile(r"^[A-Za-z0-9_]{3,32}$")
EMAIL_RE = re.compile(r"^[^@\s]+@[^@\s]+\.[^@\s]+$")
# Reject traversal and characters that are illegal in a Windows file name.
# Punctuation used in real notes (，、《》、（）) is allowed.
UNSAFE_SEGMENT_RE = re.compile(r"[\x00-\x1f\x7f\\/:*?\"<>|]")
SKIP_DIR_NAMES = {
    ".git",
    ".svn",
    ".hg",
    ".jj",
    "_data",
    ".data",
    ".Twigmark",
    "__MACOSX",
    "__pycache__",
}
SKIP_FILE_NAMES = {
    ".ds_store",
    "thumbs.db",
    "ehthumbs.db",
    "ehthumbs_vista.db",
    "desktop.ini",
}
SKIP_FILE_SUFFIXES = (
    ".tmp",
    ".temp",
    ".part",
    ".crdownload",
    ".partial",
    ".download",
    ".swp",
    ".swo",
    ".swn",
    ".asd",
    ".wbk",
    ".xlk",
    ".laccdb",
    ".ldb",
    ".orig",
    ".rej",
)

_DB_LOCK = threading.RLock()


def _utc_now() -> int:
    return int(time.time())


def _ensure_db() -> None:
    parent = os.path.dirname(DB_PATH)
    if parent:
        os.makedirs(parent, exist_ok=True)
    os.makedirs(FILES_ROOT, exist_ok=True)
    with _DB_LOCK:
        conn = sqlite3.connect(DB_PATH)
        try:
            conn.execute(
                """
                CREATE TABLE IF NOT EXISTS users (
                    id TEXT PRIMARY KEY,
                    username TEXT NOT NULL UNIQUE COLLATE NOCASE,
                    email TEXT NOT NULL UNIQUE COLLATE NOCASE,
                    password_salt TEXT NOT NULL,
                    password_hash TEXT NOT NULL,
                    created_at INTEGER NOT NULL
                )
                """
            )
            conn.execute(
                """
                CREATE TABLE IF NOT EXISTS sessions (
                    token_hash TEXT PRIMARY KEY,
                    user_id TEXT NOT NULL,
                    created_at INTEGER NOT NULL,
                    expires_at INTEGER NOT NULL,
                    FOREIGN KEY(user_id) REFERENCES users(id)
                )
                """
            )
            conn.execute(
                "CREATE INDEX IF NOT EXISTS idx_sessions_user ON sessions(user_id)"
            )
            conn.execute(
                """
                CREATE TABLE IF NOT EXISTS mcp_tokens (
                    id TEXT PRIMARY KEY,
                    user_id TEXT NOT NULL,
                    name TEXT NOT NULL,
                    token_hash TEXT NOT NULL UNIQUE,
                    created_at INTEGER NOT NULL,
                    last_used_at INTEGER,
                    FOREIGN KEY(user_id) REFERENCES users(id)
                )
                """
            )
            conn.execute(
                "CREATE INDEX IF NOT EXISTS idx_mcp_tokens_user ON mcp_tokens(user_id)"
            )
            sync_store.ensure_sync_schema(conn)
            conn.commit()
        finally:
            conn.close()
    sync_store.ensure_blob_dirs(BLOBS_ROOT)


def _connect() -> sqlite3.Connection:
    conn = sqlite3.connect(DB_PATH, check_same_thread=False)
    conn.row_factory = sqlite3.Row
    conn.execute("PRAGMA foreign_keys = ON")
    return conn


def _hash_password(password: str, salt_hex: Optional[str] = None) -> tuple[str, str]:
    salt = bytes.fromhex(salt_hex) if salt_hex else secrets.token_bytes(16)
    digest = hashlib.pbkdf2_hmac(
        "sha256", password.encode("utf-8"), salt, PBKDF2_ITERATIONS
    )
    return salt.hex(), digest.hex()


def _verify_password(password: str, salt_hex: str, expected_hash: str) -> bool:
    _, actual = _hash_password(password, salt_hex)
    return hmac.compare_digest(actual, expected_hash)


def _hash_token(token: str) -> str:
    return hashlib.sha256(token.encode("utf-8")).hexdigest()


def _new_token() -> str:
    return "tm_" + secrets.token_hex(24)


def _user_public(row: sqlite3.Row) -> dict[str, Any]:
    return {
        "id": row["id"],
        "username": row["username"],
        "email": row["email"],
        "createdAt": row["created_at"],
    }


def register_user(username: str, email: str, password: str) -> dict[str, Any]:
    username = (username or "").strip()
    email = (email or "").strip().lower()
    password = password or ""

    if not USERNAME_RE.match(username):
        raise ApiError(400, "invalid_username", "用户名需为 3–32 位字母、数字或下划线")
    if not EMAIL_RE.match(email):
        raise ApiError(400, "invalid_email", "邮箱格式不正确")
    if len(password) < 8:
        raise ApiError(400, "weak_password", "密码至少 8 位")
    if len(password) > 128:
        raise ApiError(400, "weak_password", "密码过长")

    salt, pwd_hash = _hash_password(password)
    user_id = secrets.token_hex(16)
    now = _utc_now()

    with _DB_LOCK:
        conn = _connect()
        try:
            try:
                conn.execute(
                    """
                    INSERT INTO users (id, username, email, password_salt, password_hash, created_at)
                    VALUES (?, ?, ?, ?, ?, ?)
                    """,
                    (user_id, username, email, salt, pwd_hash, now),
                )
                conn.commit()
            except sqlite3.IntegrityError as exc:
                msg = str(exc).lower()
                if "username" in msg:
                    raise ApiError(409, "username_taken", "用户名已被占用") from exc
                if "email" in msg:
                    raise ApiError(409, "email_taken", "邮箱已被注册") from exc
                raise ApiError(409, "conflict", "用户名或邮箱已存在") from exc
            row = conn.execute("SELECT * FROM users WHERE id = ?", (user_id,)).fetchone()
        finally:
            conn.close()
    return _user_public(row)


def change_password(user_id: str, current: str, new_password: str) -> None:
    current = current or ""
    new_password = new_password or ""
    if len(new_password) < 8:
        raise ApiError(400, "weak_password", "密码至少 8 位")
    if len(new_password) > 128:
        raise ApiError(400, "weak_password", "密码过长")
    with _DB_LOCK:
        conn = _connect()
        try:
            row = conn.execute("SELECT * FROM users WHERE id = ?", (user_id,)).fetchone()
            if row is None or not _verify_password(current, row["password_salt"], row["password_hash"]):
                raise ApiError(400, "bad_password", "当前密码不正确")
            salt, pwd_hash = _hash_password(new_password)
            conn.execute(
                "UPDATE users SET password_salt = ?, password_hash = ? WHERE id = ?",
                (salt, pwd_hash, user_id),
            )
            conn.commit()
        finally:
            conn.close()


def authenticate_user(identifier: str, password: str) -> dict[str, Any]:
    identifier = (identifier or "").strip()
    password = password or ""
    if not identifier or not password:
        raise ApiError(401, "unauthorized", "请提供用户名和密码")
    with _DB_LOCK:
        conn = _connect()
        try:
            if "@" in identifier:
                row = conn.execute(
                    "SELECT * FROM users WHERE email = ? COLLATE NOCASE",
                    (identifier.lower(),),
                ).fetchone()
            else:
                row = conn.execute(
                    "SELECT * FROM users WHERE username = ? COLLATE NOCASE",
                    (identifier,),
                ).fetchone()
            if row is None or not _verify_password(
                password, row["password_salt"], row["password_hash"]
            ):
                raise ApiError(401, "invalid_credentials", "用户名/邮箱或密码不正确")
            return _user_public(row)
        finally:
            conn.close()


def login_user(identifier: str, password: str) -> dict[str, Any]:
    user = authenticate_user(identifier, password)
    token = _new_token()
    now = _utc_now()
    with _DB_LOCK:
        conn = _connect()
        try:
            conn.execute(
                """
                INSERT INTO sessions (token_hash, user_id, created_at, expires_at)
                VALUES (?, ?, ?, ?)
                """,
                (_hash_token(token), user["id"], now, now + TOKEN_TTL_SECONDS),
            )
            conn.commit()
        finally:
            conn.close()

    return {
        "token": token,
        "expiresIn": TOKEN_TTL_SECONDS,
        "user": user,
    }


def resolve_session(token: str) -> dict[str, Any]:
    if not token or not token.startswith("tm_") or token.startswith("tmk_"):
        raise ApiError(401, "unauthorized", "未登录或令牌无效")
    token_hash = _hash_token(token)
    now = _utc_now()
    with _DB_LOCK:
        conn = _connect()
        try:
            row = conn.execute(
                """
                SELECT u.* FROM sessions s
                JOIN users u ON u.id = s.user_id
                WHERE s.token_hash = ? AND s.expires_at > ?
                """,
                (token_hash, now),
            ).fetchone()
            if row is None:
                raise ApiError(401, "unauthorized", "未登录或令牌已过期")
            return _user_public(row)
        finally:
            conn.close()


def resolve_access(token: str) -> dict[str, Any]:
    if token.startswith("tmk_"):
        return resolve_mcp_token(token)
    return resolve_session(token)


def resolve_mcp_token(token: str) -> dict[str, Any]:
    if not token.startswith("tmk_"):
        raise ApiError(401, "unauthorized", "令牌无效")
    token_hash = _hash_token(token)
    now = _utc_now()
    with _DB_LOCK:
        conn = _connect()
        try:
            row = conn.execute(
                """
                SELECT u.* FROM mcp_tokens t
                JOIN users u ON u.id = t.user_id
                WHERE t.token_hash = ?
                """,
                (token_hash,),
            ).fetchone()
            if row is None:
                raise ApiError(401, "unauthorized", "令牌无效或已作废")
            conn.execute(
                "UPDATE mcp_tokens SET last_used_at = ? WHERE token_hash = ?",
                (now, token_hash),
            )
            conn.commit()
            return _user_public(row)
        finally:
            conn.close()


def list_mcp_tokens(user_id: str) -> list[dict[str, Any]]:
    with _DB_LOCK:
        conn = _connect()
        try:
            rows = conn.execute(
                """
                SELECT id, name, created_at, last_used_at
                FROM mcp_tokens WHERE user_id = ?
                ORDER BY created_at DESC
                """,
                (user_id,),
            ).fetchall()
        finally:
            conn.close()
    return [
        {
            "id": row["id"],
            "name": row["name"],
            "createdAt": row["created_at"],
            "lastUsedAt": row["last_used_at"],
        }
        for row in rows
    ]


def create_mcp_token(user_id: str, name: str) -> dict[str, Any]:
    label = (name or "").strip() or "MCP"
    if len(label) > 40:
        raise ApiError(400, "invalid_name", "名称不超过 40 个字")
    token = "tmk_" + secrets.token_hex(24)
    token_id = secrets.token_hex(8)
    now = _utc_now()
    with _DB_LOCK:
        conn = _connect()
        try:
            count = conn.execute(
                "SELECT COUNT(*) AS n FROM mcp_tokens WHERE user_id = ?",
                (user_id,),
            ).fetchone()["n"]
            if count >= 20:
                raise ApiError(400, "too_many", "最多保留 20 个令牌，请先作废不用的")
            conn.execute(
                """
                INSERT INTO mcp_tokens (id, user_id, name, token_hash, created_at, last_used_at)
                VALUES (?, ?, ?, ?, ?, NULL)
                """,
                (token_id, user_id, label, _hash_token(token), now),
            )
            conn.commit()
        finally:
            conn.close()
    return {"id": token_id, "name": label, "token": token, "createdAt": now}


def revoke_mcp_token(user_id: str, token_id: str) -> None:
    with _DB_LOCK:
        conn = _connect()
        try:
            cur = conn.execute(
                "DELETE FROM mcp_tokens WHERE id = ? AND user_id = ?",
                (token_id, user_id),
            )
            conn.commit()
            if cur.rowcount == 0:
                raise ApiError(404, "not_found", "令牌不存在")
        finally:
            conn.close()


def logout_session(token: str) -> None:
    if not token:
        return
    with _DB_LOCK:
        conn = _connect()
        try:
            conn.execute(
                "DELETE FROM sessions WHERE token_hash = ?", (_hash_token(token),)
            )
            conn.commit()
        finally:
            conn.close()


def _user_dir(user_id: str) -> str:
    path = os.path.join(FILES_ROOT, user_id)
    os.makedirs(path, exist_ok=True)
    return path


def _normalize_rel_path(name: str) -> str:
    """Validate and normalize a relative path inside the user tree."""
    raw = unquote(name or "").strip().replace("\\", "/")
    while raw.startswith("/"):
        raw = raw[1:]
    if not raw or raw in (".", "..") or ".." in raw.split("/"):
        raise ApiError(400, "invalid_path", "相对路径不合法")
    parts: list[str] = []
    for part in raw.split("/"):
        if part in ("", "."):
            continue
        if not _segment_ok(part):
            raise ApiError(400, "invalid_path", f"路径段不合法: {part}")
        parts.append(part)
    if not parts:
        raise ApiError(400, "invalid_path", "相对路径不合法")
    return "/".join(parts)


def _resolve_user_path(user_id: str, rel: str) -> tuple[str, str]:
    safe = _normalize_rel_path(rel)
    root = os.path.realpath(_user_dir(user_id))
    full = os.path.realpath(os.path.join(root, *safe.split("/")))
    if full != root and not full.startswith(root + os.sep):
        raise ApiError(400, "invalid_path", "路径越界")
    return safe, full


def _segment_ok(part: str) -> bool:
    return bool(part) and part not in (".", "..") and UNSAFE_SEGMENT_RE.search(part) is None


def _should_skip_dir(name: str) -> bool:
    return name in SKIP_DIR_NAMES


def _should_skip_file(name: str) -> bool:
    if not name:
        return True
    lower = name.lower()
    if lower in SKIP_FILE_NAMES:
        return True
    # Office owner file (~$202609.xlsx), LibreOffice lock, AppleDouble.
    if name.startswith("~$") or name.startswith("._") or name.startswith(".~lock."):
        return True
    if name.endswith("~"):
        return True
    return lower.endswith(SKIP_FILE_SUFFIXES)


def list_user_files(user_id: str) -> list[dict[str, Any]]:
    root = _user_dir(user_id)
    items: list[dict[str, Any]] = []
    for dirpath, dirnames, filenames in os.walk(root):
        dirnames[:] = sorted(d for d in dirnames if not _should_skip_dir(d))
        rel_dir = os.path.relpath(dirpath, root)
        if rel_dir == ".":
            rel_dir = ""
        for filename in sorted(filenames):
            if _should_skip_file(filename):
                continue
            full = os.path.join(dirpath, filename)
            if not os.path.isfile(full):
                continue
            rel = filename if not rel_dir else f"{rel_dir.replace(os.sep, '/')}/{filename}"
            st = os.stat(full)
            items.append(
                {
                    "path": rel,
                    "name": filename,
                    "size": st.st_size,
                    "updatedAt": int(st.st_mtime),
                }
            )
    return items


def read_user_file(user_id: str, name: str) -> bytes:
    safe, full = _resolve_user_path(user_id, name)
    if not os.path.isfile(full):
        raise ApiError(404, "not_found", f"文件不存在: {safe}")
    with open(full, "rb") as fh:
        return fh.read()


def write_user_file(user_id: str, name: str, content: bytes) -> dict[str, Any]:
    if content is None:
        content = b""
    if len(content) > MAX_FILE_BYTES:
        raise ApiError(413, "payload_too_large", "文件过大")
    safe, full = _resolve_user_path(user_id, name)
    parent = os.path.dirname(full)
    os.makedirs(parent, exist_ok=True)
    tmp = full + ".tmp"
    with open(tmp, "wb") as fh:
        fh.write(content)
    os.replace(tmp, full)
    st = os.stat(full)
    return {"path": safe, "name": os.path.basename(safe), "size": st.st_size, "updatedAt": int(st.st_mtime)}


def change_account_file(user_id: str, rel: str, content: Optional[bytes], message: str) -> dict[str, Any]:
    """Add, replace, or delete one path by writing a new sync commit.

    ``content is None`` deletes the path. The checkout is updated to match,
    so a later desktop pull sees the same tree.
    """
    return _change_account_file(user_id, rel, content, message, True)


def change_account_file_live(user_id: str, rel: str, content: Optional[bytes]) -> dict[str, Any]:
    """Add, replace, or delete one path in the live tree. Does not create a version."""
    return _change_account_file(user_id, rel, content, "", False)


def _change_account_file(
    user_id: str, rel: str, content: Optional[bytes], message: str, versioned: bool
) -> dict[str, Any]:
    """Shared writer for a versioned commit or a live-only update."""
    safe = _normalize_rel_path(rel)
    if content is not None:
        base = safe.split("/")[-1]
        if _should_skip_file(base) or any(part in SKIP_DIR_NAMES for part in safe.split("/")):
            raise ApiError(400, "ignored_file", "临时文件不会写入同步记录")
    now = _utc_now()
    with _DB_LOCK:
        conn = _connect()
        try:
            sync_store.ensure_sync_schema(conn)
            head = sync_store.get_head(conn, user_id)
            parent_id = head["id"] if head else None
            entries: list[dict[str, Any]] = []
            found = False
            sync_store.ensure_live(conn, user_id, now)
            rows = conn.execute(
                "SELECT path, blob_hash, size FROM sync_live_entries WHERE user_id = ? ORDER BY path",
                (user_id,),
            ).fetchall()
            if rows or parent_id:
                if not rows and parent_id:
                    rows = conn.execute(
                        "SELECT path, blob_hash, size FROM sync_tree_entries WHERE commit_id = ? ORDER BY path",
                        (parent_id,),
                    ).fetchall()
                for row in rows:
                    if row["path"] == safe:
                        found = True
                        continue
                    entries.append(
                        {"path": row["path"], "blobHash": row["blob_hash"], "size": row["size"]}
                    )
            if content is None:
                if not found:
                    raise ApiError(404, "not_found", f"文件不存在: {safe}")
            else:
                digest = sync_store.sha256_bytes(content)
                sync_store.put_blob(conn, BLOBS_ROOT, user_id, digest, content, now)
                entries.append({"path": safe, "blobHash": digest, "size": len(content)})
            if not versioned:
                current = {row["path"]: (row["blobHash"], int(row["size"])) for row in entries}
                blobs = {}
                if content is not None:
                    blobs[safe] = content
                published = sync_store.publish_live_tree(
                    conn, BLOBS_ROOT, user_id, current, blobs, now
                )
                if content is None:
                    full = os.path.join(_user_dir(user_id), *safe.split("/"))
                    try:
                        os.remove(full)
                    except OSError:
                        pass
                else:
                    write_user_file(user_id, safe, content)
                conn.commit()
                return published
            commit = sync_store.create_commit(
                conn,
                BLOBS_ROOT,
                user_id,
                parent_id,
                message,
                entries,
                now,
                _normalize_rel_path,
            )
            sync_store.materialize_commit(
                conn,
                BLOBS_ROOT,
                _user_dir(user_id),
                user_id,
                commit["id"],
                _normalize_rel_path,
            )
            conn.commit()
            sync_store.delete_blob_files(BLOBS_ROOT, user_id, commit.pop("prunedBlobs", []))
            return commit
        finally:
            conn.close()


def commit_user_checkout(user_id: str, message: str) -> Optional[dict[str, Any]]:
    """Publish checkout changes from a Java MCP tool into the live tree.

    This bumps the content revision. It does not create a history version.
    Shared ``.data`` files already in the current tree stay in the tree.
    """
    root = _user_dir(user_id)
    now = _utc_now()
    with _DB_LOCK:
        conn = _connect()
        try:
            sync_store.ensure_sync_schema(conn)
            sync_store.ensure_live(conn, user_id, now)
            previous: dict[str, tuple[str, int]] = {}
            rows = conn.execute(
                "SELECT path, blob_hash, size FROM sync_live_entries WHERE user_id = ?",
                (user_id,),
            ).fetchall()
            for row in rows:
                previous[row["path"]] = (row["blob_hash"], int(row["size"]))
            current: dict[str, tuple[str, int]] = {}
            for dirpath, dirnames, filenames in os.walk(root):
                dirnames[:] = sorted(d for d in dirnames if not _should_skip_dir(d))
                for name in filenames:
                    if _should_skip_file(name):
                        continue
                    full = os.path.join(dirpath, name)
                    rel = os.path.relpath(full, root).replace(os.sep, "/")
                    try:
                        safe = _normalize_rel_path(rel)
                    except ApiError:
                        continue
                    try:
                        size = os.path.getsize(full)
                    except OSError:
                        if safe in previous:
                            current[safe] = previous[safe]
                        continue
                    if size > MAX_FILE_BYTES:
                        if safe in previous:
                            current[safe] = previous[safe]
                        continue
                    with open(full, "rb") as fh:
                        data = fh.read()
                    digest = sync_store.sha256_bytes(data)
                    current[safe] = (digest, len(data))
            for path, meta in previous.items():
                if not path.startswith(".data/"):
                    continue
                full = os.path.join(root, *path.split("/"))
                if not os.path.isfile(full):
                    continue
                with open(full, "rb") as fh:
                    data = fh.read()
                digest = sync_store.sha256_bytes(data)
                current[path] = (digest, len(data))
            data_root = os.path.join(root, ".data")
            if os.path.isdir(data_root):
                for dirpath, dirnames, filenames in os.walk(data_root):
                    for name in filenames:
                        full = os.path.join(dirpath, name)
                        rel = os.path.relpath(full, root).replace(os.sep, "/")
                        if rel in current or not _shared_checkout_config(rel):
                            continue
                        with open(full, "rb") as fh:
                            data = fh.read()
                        if len(data) > MAX_FILE_BYTES:
                            continue
                        current[rel] = (sync_store.sha256_bytes(data), len(data))
            if current == previous:
                return None
            blobs: dict[str, bytes] = {}
            for path, (digest, size) in current.items():
                old = previous.get(path)
                if old is not None and old[0] == digest and old[1] == size:
                    continue
                blob = os.path.join(root, *path.split("/"))
                with open(blob, "rb") as fh:
                    blobs[path] = fh.read()
            published = sync_store.publish_live_tree(
                conn, BLOBS_ROOT, user_id, current, blobs, now
            )
            conn.commit()
            return published
        finally:
            conn.close()


def _shared_checkout_config(path: str) -> bool:
    if path == ".data/.twigmarkignore":
        return True
    if path in {
        ".data/tag-colors.properties",
        ".data/workspace-item-colors.properties",
        ".data/tag-groups.properties",
        ".data/favorite-tag-groups.properties",
        ".data/map-tab-groups.properties",
        ".data/auto.mmfilter",
        ".data/ribbons/accelerator-windows.properties",
        ".data/templates/standard.mm",
        ".data/scanner.xml",
        ".data/formats.xml",
        ".data/sync/ui-state.properties",
        ".data/sync/workspace-expanded.properties",
        ".data/sync/todoist-sync-map.properties",
        ".data/sync/todoist.local.properties",
        ".data/sync/twigmark-account.properties",
        ".data/sync/timeline-sync.properties",
        ".data/sync/encryption.properties",
    }:
        return True
    if path.startswith(".data/session-open-maps") and path.endswith(".properties") and path.count("/") == 1:
        return True
    return path.startswith(".data/") and path.endswith("/favorites.settings")


def delete_user_file(user_id: str, name: str) -> None:
    safe, full = _resolve_user_path(user_id, name)
    if not os.path.isfile(full):
        raise ApiError(404, "not_found", f"文件不存在: {safe}")
    os.remove(full)


class ApiError(Exception):
    def __init__(self, status: int, code: str, message: str):
        super().__init__(message)
        self.status = status
        self.code = code
        self.message = message


class AuthHandler(BaseHTTPRequestHandler):
    server_version = "TwigmarkAuth/1.0"

    def log_message(self, fmt: str, *args: Any) -> None:
        sys_stderr = __import__("sys").stderr
        sys_stderr.write("%s - %s\n" % (self.address_string(), fmt % args))

    def _origin_allowed(self) -> Optional[str]:
        origin = self.headers.get("Origin")
        if not origin:
            return None
        if origin in CORS_ORIGINS or "*" in CORS_ORIGINS:
            return origin
        return None

    def _set_cors(self) -> None:
        origin = self._origin_allowed()
        if origin:
            self.send_header("Access-Control-Allow-Origin", origin)
            self.send_header("Vary", "Origin")
            self.send_header("Access-Control-Allow-Headers", "Content-Type, Authorization")
            self.send_header("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS")
            self.send_header("Access-Control-Max-Age", "86400")

    def _read_body(self, max_bytes: int) -> bytes:
        length = int(self.headers.get("Content-Length") or "0")
        if length <= 0:
            return b""
        if length > max_bytes:
            raise ApiError(413, "payload_too_large", "请求体过大")
        return self.rfile.read(length)

    def _read_json(self) -> dict[str, Any]:
        raw = self._read_body(1_000_000)
        if not raw:
            return {}
        try:
            data = json.loads(raw.decode("utf-8"))
        except (UnicodeDecodeError, json.JSONDecodeError) as exc:
            raise ApiError(400, "invalid_json", "JSON 无效") from exc
        if not isinstance(data, dict):
            raise ApiError(400, "invalid_json", "请求体须为 JSON 对象")
        return data

    def _bearer(self) -> str:
        auth = self.headers.get("Authorization") or ""
        if auth.lower().startswith("bearer "):
            return auth[7:].strip()
        return ""

    def _send(self, status: int, payload: dict[str, Any]) -> None:
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self._set_cors()
        self.end_headers()
        self.wfile.write(body)

    def _send_bytes(self, status: int, body: bytes, content_type: str) -> None:
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        self._set_cors()
        self.end_headers()
        self.wfile.write(body)

    def _send_error(self, err: ApiError) -> None:
        self._send(
            err.status,
            {"ok": False, "error": err.code, "message": err.message},
        )

    def do_OPTIONS(self) -> None:  # noqa: N802
        self.send_response(204)
        self._set_cors()
        self.end_headers()

    def do_GET(self) -> None:  # noqa: N802
        try:
            path = urlparse(self.path).path
            path_norm = path.rstrip("/") or "/"
            if path_norm == "/health":
                self._send(200, {"ok": True, "service": "twigmark-auth"})
                return
            if path_norm == "/mcp":
                self._send(200, mcp_gateway.public_info())
                return
            if path_norm == "/api/account/tokens":
                user = resolve_session(self._bearer())
                self._send(200, {"ok": True, "tokens": list_mcp_tokens(user["id"])})
                return
            if path_norm == "/api/auth/me":
                user = resolve_session(self._bearer())
                self._send(200, {"ok": True, "user": user})
                return
            if path_norm == "/api/files":
                user = resolve_session(self._bearer())
                files = list_user_files(user["id"])
                self._send(200, {"ok": True, "files": files})
                return
            if path_norm.startswith("/api/files/"):
                user = resolve_session(self._bearer())
                name = path_norm[len("/api/files/") :]
                data = read_user_file(user["id"], name)
                self._send_bytes(200, data, "application/octet-stream")
                return
            if path_norm == "/api/sync/head":
                user = resolve_session(self._bearer())
                with _DB_LOCK:
                    conn = _connect()
                    try:
                        sync_store.ensure_sync_schema(conn)
                        head = sync_store.get_head(conn, user["id"])
                        commit_count = sync_store.count_commits(conn, user["id"])
                        live = sync_store.live_state(conn, user["id"], _utc_now())
                        conn.commit()
                    finally:
                        conn.close()
                self._send(
                    200,
                    {
                        "ok": True,
                        "head": head,
                        "commitCount": commit_count,
                        "revision": live["revision"],
                        "checkpointRevision": live["checkpointRevision"],
                        "liveUpdatedAt": live["updatedAt"],
                    },
                )
                return
            if path_norm == "/api/sync/file-versions":
                user = resolve_session(self._bearer())
                qs = sync_store.parse_query(self.path)
                rel = _normalize_rel_path((qs.get("path") or [""])[0])
                limit = int((qs.get("limit") or ["40"])[0])
                with _DB_LOCK:
                    conn = _connect()
                    try:
                        sync_store.ensure_sync_schema(conn)
                        versions = sync_store.list_file_versions(conn, user["id"], rel, limit)
                    finally:
                        conn.close()
                self._send(200, {"ok": True, "path": rel, "versions": versions})
                return
            if path_norm == "/api/sync/changes":
                user = resolve_session(self._bearer())
                qs = sync_store.parse_query(self.path)
                commit_id = (qs.get("commit") or [""])[0]
                with _DB_LOCK:
                    conn = _connect()
                    try:
                        sync_store.ensure_sync_schema(conn)
                        changes = sync_store.commit_changes(conn, user["id"], commit_id, BLOBS_ROOT)
                    finally:
                        conn.close()
                self._send(200, {"ok": True, **changes})
                return
            if path_norm == "/api/sync/history":
                user = resolve_session(self._bearer())
                qs = sync_store.parse_query(self.path)
                limit = int((qs.get("limit") or ["20"])[0])
                with _DB_LOCK:
                    conn = _connect()
                    try:
                        sync_store.ensure_sync_schema(conn)
                        items = sync_store.list_history(conn, user["id"], limit)
                    finally:
                        conn.close()
                self._send(200, {"ok": True, "commits": items})
                return
            if path_norm == "/api/sync/tree":
                user = resolve_session(self._bearer())
                qs = sync_store.parse_query(self.path)
                if (qs.get("live") or [""])[0] in ("1", "true", "yes"):
                    limit = int((qs.get("limit") or [str(sync_store.DEFAULT_PAGE)])[0])
                    cursor = unquote((qs.get("cursor") or [""])[0])
                    with _DB_LOCK:
                        conn = _connect()
                        try:
                            sync_store.ensure_sync_schema(conn)
                            page = sync_store.list_live_tree_page(
                                conn, user["id"], _utc_now(), limit, cursor
                            )
                            conn.commit()
                        finally:
                            conn.close()
                    self._send(200, {"ok": True, **page})
                    return
                commit_id = (qs.get("commit") or [""])[0]
                if not commit_id:
                    with _DB_LOCK:
                        conn = _connect()
                        try:
                            head = sync_store.get_head(conn, user["id"])
                        finally:
                            conn.close()
                    if head is None:
                        self._send(
                            200,
                            {
                                "ok": True,
                                "commitId": None,
                                "entries": [],
                                "nextCursor": None,
                                "hasMore": False,
                            },
                        )
                        return
                    commit_id = head["id"]
                limit = int((qs.get("limit") or [str(sync_store.DEFAULT_PAGE)])[0])
                cursor = unquote((qs.get("cursor") or [""])[0])
                with _DB_LOCK:
                    conn = _connect()
                    try:
                        page = sync_store.list_tree_page(
                            conn, user["id"], commit_id, limit, cursor
                        )
                    finally:
                        conn.close()
                self._send(200, {"ok": True, **page})
                return
            if path_norm.startswith("/api/sync/blob/"):
                user = resolve_session(self._bearer())
                digest = path_norm[len("/api/sync/blob/") :]
                with _DB_LOCK:
                    conn = _connect()
                    try:
                        data = sync_store.get_blob_bytes(
                            conn, BLOBS_ROOT, user["id"], digest
                        )
                    finally:
                        conn.close()
                self._send_bytes(200, data, "application/octet-stream")
                return
            raise ApiError(404, "not_found", "接口不存在")
        except sync_store.SyncError as err:
            self._send_error(ApiError(err.status, err.code, err.message))
        except ApiError as err:
            self._send_error(err)
        except Exception as exc:  # noqa: BLE001
            self._send_error(ApiError(500, "server_error", str(exc)))

    def _handle_mcp(self) -> None:
        try:
            raw = self._read_body(1_000_000)
            status, payload = mcp_gateway.handle(
                sys.modules[__name__], self.headers.get("Authorization") or "", raw
            )
        except ApiError as err:
            status = err.status
            payload = {
                "jsonrpc": "2.0",
                "id": None,
                "error": {"code": -32001, "message": err.message},
            }
        if payload is None:
            self.send_response(status)
            self.send_header("Content-Length", "0")
            self._set_cors()
            self.end_headers()
            return
        if isinstance(payload, dict) and "batch" in payload and isinstance(payload["batch"], list):
            payload = payload["batch"]
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self._set_cors()
        self.end_headers()
        self.wfile.write(body)

    def do_POST(self) -> None:  # noqa: N802
        try:
            path = urlparse(self.path).path.rstrip("/") or "/"
            if path == "/mcp":
                self._handle_mcp()
                return
            data = self._read_json()
            if path == "/api/auth/register":
                user = register_user(
                    str(data.get("username", "")),
                    str(data.get("email", "")),
                    str(data.get("password", "")),
                )
                self._send(201, {"ok": True, "user": user})
                return
            if path == "/api/auth/login":
                identifier = data.get("username") or data.get("email") or data.get("login") or ""
                result = login_user(str(identifier), str(data.get("password", "")))
                self._send(200, {"ok": True, **result})
                return
            if path == "/api/auth/logout":
                logout_session(self._bearer())
                self._send(200, {"ok": True})
                return
            if path == "/api/account/tokens":
                user = resolve_session(self._bearer())
                created = create_mcp_token(user["id"], str(data.get("name") or ""))
                self._send(201, {"ok": True, **created})
                return
            if path == "/api/account/password":
                user = resolve_session(self._bearer())
                change_password(
                    user["id"],
                    str(data.get("currentPassword") or ""),
                    str(data.get("newPassword") or ""),
                )
                self._send(200, {"ok": True})
                return
            if path == "/api/sync/restore":
                user = resolve_session(self._bearer())
                rel = _normalize_rel_path(str(data.get("path") or ""))
                commit_id = str(data.get("commitId") or "")
                with _DB_LOCK:
                    conn = _connect()
                    try:
                        sync_store.ensure_sync_schema(conn)
                        digest = sync_store.file_blob_at(conn, user["id"], commit_id, rel)
                        if not digest:
                            raise ApiError(404, "not_found", "这一版没有这个文件")
                        content = sync_store.get_blob_bytes(conn, BLOBS_ROOT, user["id"], digest)
                    finally:
                        conn.close()
                commit = change_account_file(user["id"], rel, content, "website restore " + rel)
                self._send(200, {"ok": True, "commit": commit})
                return
            if path == "/api/sync/blobs/check":
                user = resolve_session(self._bearer())
                hashes = data.get("hashes") or []
                if not isinstance(hashes, list):
                    raise ApiError(400, "invalid_json", "hashes 须为数组")
                if len(hashes) > sync_store.MAX_CHECK_HASHES:
                    raise ApiError(400, "too_many", "一次最多检查 2000 个 hash")
                with _DB_LOCK:
                    conn = _connect()
                    try:
                        missing = sync_store.missing_blobs(
                            conn,
                            BLOBS_ROOT,
                            user["id"],
                            [str(h).lower() for h in hashes],
                        )
                    finally:
                        conn.close()
                self._send(200, {"ok": True, "missing": missing})
                return
            if path == "/api/sync/commits":
                user = resolve_session(self._bearer())
                parent_id = data.get("parentId") or data.get("parent_id")
                if parent_id is not None:
                    parent_id = str(parent_id) or None
                message = str(data.get("message") or "")
                entries = data.get("entries") or []
                if not isinstance(entries, list):
                    raise ApiError(400, "invalid_json", "entries 须为数组")
                with _DB_LOCK:
                    conn = _connect()
                    try:
                        sync_store.ensure_sync_schema(conn)
                        commit = sync_store.create_commit(
                            conn,
                            BLOBS_ROOT,
                            user["id"],
                            parent_id,
                            message,
                            entries,
                            _utc_now(),
                            _normalize_rel_path,
                        )
                        sync_store.materialize_commit(
                            conn,
                            BLOBS_ROOT,
                            _user_dir(user["id"]),
                            user["id"],
                            commit["id"],
                            _normalize_rel_path,
                        )
                        conn.commit()
                        sync_store.delete_blob_files(
                            BLOBS_ROOT, user["id"], commit.pop("prunedBlobs", [])
                        )
                    finally:
                        conn.close()
                self._send(201, {"ok": True, "commit": commit})
                return
            if path == "/api/sync/live":
                user = resolve_session(self._bearer())
                changes = data.get("changes") or []
                if not isinstance(changes, list):
                    raise ApiError(400, "invalid_json", "changes 须为数组")
                try:
                    base_revision = int(data.get("baseRevision") or 0)
                except (TypeError, ValueError):
                    raise ApiError(400, "invalid_revision", "baseRevision 须为整数")
                with _DB_LOCK:
                    conn = _connect()
                    try:
                        sync_store.ensure_sync_schema(conn)
                        result = sync_store.apply_live_changes(
                            conn,
                            BLOBS_ROOT,
                            user["id"],
                            base_revision,
                            changes,
                            _utc_now(),
                            _normalize_rel_path,
                        )
                        sync_store.materialize_live_changes(
                            conn,
                            BLOBS_ROOT,
                            _user_dir(user["id"]),
                            user["id"],
                            result["updated"],
                            result["deleted"],
                            _normalize_rel_path,
                        )
                        conn.commit()
                    except Exception:
                        conn.rollback()
                        raise
                    finally:
                        conn.close()
                self._send(200, {"ok": True, **result})
                return
            if path == "/api/sync/checkpoint":
                user = resolve_session(self._bearer())
                message = str(data.get("message") or "")
                with _DB_LOCK:
                    conn = _connect()
                    try:
                        sync_store.ensure_sync_schema(conn)
                        now = _utc_now()
                        live = sync_store.live_state(conn, user["id"], now)
                        head = sync_store.get_head(conn, user["id"])
                        if live["revision"] == live["checkpointRevision"] and head is not None:
                            conn.commit()
                            self._send(
                                200,
                                {
                                    "ok": True,
                                    "created": False,
                                    "commit": head,
                                    "revision": live["revision"],
                                },
                            )
                            return
                        parent_id = head["id"] if head else None
                        entries = sync_store.live_commit_entries(conn, user["id"], now)
                        commit = sync_store.create_commit(
                            conn,
                            BLOBS_ROOT,
                            user["id"],
                            parent_id,
                            message,
                            entries,
                            now,
                            _normalize_rel_path,
                            False,
                        )
                        sync_store.mark_checkpoint(conn, user["id"], live["revision"])
                        conn.commit()
                        sync_store.delete_blob_files(
                            BLOBS_ROOT, user["id"], commit.pop("prunedBlobs", [])
                        )
                    except Exception:
                        conn.rollback()
                        raise
                    finally:
                        conn.close()
                self._send(201, {"ok": True, "created": True, "commit": commit, "revision": live["revision"]})
                return
            raise ApiError(404, "not_found", "接口不存在")
        except sync_store.SyncError as err:
            self._send_error(ApiError(err.status, err.code, err.message))
        except ApiError as err:
            self._send_error(err)
        except Exception as exc:  # noqa: BLE001
            self._send_error(ApiError(500, "server_error", str(exc)))

    def do_PUT(self) -> None:  # noqa: N802
        try:
            path = urlparse(self.path).path
            path_norm = path.rstrip("/") or "/"
            if path_norm.startswith("/api/sync/blob/"):
                user = resolve_session(self._bearer())
                digest = path_norm[len("/api/sync/blob/") :].lower()
                content = self._read_body(MAX_FILE_BYTES)
                with _DB_LOCK:
                    conn = _connect()
                    try:
                        sync_store.ensure_sync_schema(conn)
                        meta = sync_store.put_blob(
                            conn,
                            BLOBS_ROOT,
                            user["id"],
                            digest,
                            content,
                            _utc_now(),
                        )
                        conn.commit()
                    finally:
                        conn.close()
                self._send(200, {"ok": True, "blob": meta})
                return
            if path_norm.startswith("/api/account/file/"):
                user = resolve_session(self._bearer())
                name = path_norm[len("/api/account/file/") :]
                content = self._read_body(MAX_FILE_BYTES)
                commit = change_account_file(user["id"], name, content, "website upload")
                self._send(200, {"ok": True, "commit": commit})
                return
            if not path_norm.startswith("/api/files/"):
                raise ApiError(404, "not_found", "接口不存在")
            user = resolve_session(self._bearer())
            name = path_norm[len("/api/files/") :]
            content = self._read_body(MAX_FILE_BYTES)
            meta = write_user_file(user["id"], name, content)
            self._send(200, {"ok": True, "file": meta})
        except sync_store.SyncError as err:
            self._send_error(ApiError(err.status, err.code, err.message))
        except ApiError as err:
            self._send_error(err)
        except Exception as exc:  # noqa: BLE001
            self._send_error(ApiError(500, "server_error", str(exc)))

    def do_DELETE(self) -> None:  # noqa: N802
        try:
            path = urlparse(self.path).path
            path_norm = path.rstrip("/") or "/"
            if path_norm.startswith("/api/account/tokens/"):
                user = resolve_session(self._bearer())
                token_id = path_norm[len("/api/account/tokens/") :]
                revoke_mcp_token(user["id"], token_id)
                self._send(200, {"ok": True})
                return
            if path_norm.startswith("/api/account/file/"):
                user = resolve_session(self._bearer())
                name = path_norm[len("/api/account/file/") :]
                commit = change_account_file(user["id"], name, None, "website delete")
                self._send(200, {"ok": True, "commit": commit})
                return
            if not path_norm.startswith("/api/files/"):
                raise ApiError(404, "not_found", "接口不存在")
            user = resolve_session(self._bearer())
            name = path_norm[len("/api/files/") :]
            delete_user_file(user["id"], name)
            self._send(200, {"ok": True})
        except sync_store.SyncError as err:
            self._send_error(ApiError(err.status, err.code, err.message))
        except ApiError as err:
            self._send_error(err)
        except Exception as exc:  # noqa: BLE001
            self._send_error(ApiError(500, "server_error", str(exc)))


def main() -> None:
    _ensure_db()
    server = ThreadingHTTPServer((HOST, PORT), AuthHandler)
    print(
        f"Twigmark auth listening on http://{HOST}:{PORT} (db={DB_PATH}, files={FILES_ROOT})",
        flush=True,
    )
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\nShutting down", flush=True)
        server.server_close()


if __name__ == "__main__":
    main()
