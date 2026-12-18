"""Git-like incremental sync store: content-addressed blobs + commits + trees.

Layout:
  BLOBS_ROOT/<hh>/<hash>          raw bytes keyed by sha256 hex
  SQLite tables: sync_blobs, sync_commits, sync_tree_entries, sync_heads

Protocol sketch (per user):
  HEAD → commit id
  commit → ordered list of (path → blob_hash)
  push = upload missing blobs + create commit (parent must be current HEAD)
  pull = paginate tree at HEAD, download missing blobs, materialize checkout
"""

from __future__ import annotations

import hashlib
import json
import os
import sqlite3
import threading
from typing import Any, Optional

from urllib.parse import parse_qs, unquote, urlparse

# Imported lazily-compatible helpers expected from app.py callers
# (path validation / materialize reuse app functions via callbacks).

HASH_RE = __import__("re").compile(r"^[a-f0-9]{64}$")
DEFAULT_PAGE = 500
MAX_PAGE = 2000
MAX_CHECK_HASHES = 2000
MAX_COMMIT_ENTRIES = 100_000
# Per path: keep the current content plus older copies, at most this many.
KEEP_FILE_VERSIONS = 10
# Historical copies older than this may be removed. The current copy stays.
FILE_VERSION_MAX_AGE_SECONDS = 183 * 24 * 60 * 60


class SyncError(Exception):
    def __init__(self, status: int, code: str, message: str):
        super().__init__(message)
        self.status = status
        self.code = code
        self.message = message


def ensure_sync_schema(conn: sqlite3.Connection) -> None:
    # Migrate early global-hash blob table if present.
    row = conn.execute(
        "SELECT name FROM sqlite_master WHERE type='table' AND name='sync_blobs'"
    ).fetchone()
    if row is not None:
        cols = {r[1] for r in conn.execute("PRAGMA table_info(sync_blobs)").fetchall()}
        if "user_id" not in cols:
            conn.execute("DROP TABLE sync_blobs")
    conn.executescript(
        """
        CREATE TABLE IF NOT EXISTS sync_blobs (
            user_id TEXT NOT NULL,
            hash TEXT NOT NULL,
            size INTEGER NOT NULL,
            created_at INTEGER NOT NULL,
            PRIMARY KEY (user_id, hash)
        );
        CREATE TABLE IF NOT EXISTS sync_commits (
            id TEXT PRIMARY KEY,
            user_id TEXT NOT NULL,
            parent_id TEXT,
            message TEXT NOT NULL DEFAULT '',
            created_at INTEGER NOT NULL,
            entry_count INTEGER NOT NULL,
            tree_digest TEXT NOT NULL
        );
        CREATE INDEX IF NOT EXISTS idx_sync_commits_user_time
            ON sync_commits(user_id, created_at DESC);
        CREATE TABLE IF NOT EXISTS sync_tree_entries (
            commit_id TEXT NOT NULL,
            path TEXT NOT NULL,
            blob_hash TEXT NOT NULL,
            size INTEGER NOT NULL,
            PRIMARY KEY (commit_id, path)
        );
        CREATE INDEX IF NOT EXISTS idx_sync_tree_commit_path
            ON sync_tree_entries(commit_id, path);
        CREATE TABLE IF NOT EXISTS sync_heads (
            user_id TEXT PRIMARY KEY,
            commit_id TEXT NOT NULL
        );
        """
    )


def blob_path(blobs_root: str, user_id: str, digest: str) -> str:
    return os.path.join(blobs_root, user_id, digest[:2], digest)


def ensure_blob_dirs(blobs_root: str) -> None:
    os.makedirs(blobs_root, exist_ok=True)


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def put_blob(
    conn: sqlite3.Connection,
    blobs_root: str,
    user_id: str,
    digest: str,
    content: bytes,
    now: int,
) -> dict[str, Any]:
    if not HASH_RE.match(digest):
        raise SyncError(400, "invalid_hash", "blob hash 须为 64 位小写 hex")
    actual = sha256_bytes(content)
    if actual != digest:
        raise SyncError(400, "hash_mismatch", "内容与声明的 hash 不一致")
    path = blob_path(blobs_root, user_id, digest)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    if not os.path.isfile(path):
        tmp = path + ".tmp"
        with open(tmp, "wb") as fh:
            fh.write(content)
        os.replace(tmp, path)
    row = conn.execute(
        "SELECT hash FROM sync_blobs WHERE user_id = ? AND hash = ?",
        (user_id, digest),
    ).fetchone()
    if row is None:
        conn.execute(
            "INSERT INTO sync_blobs(user_id, hash, size, created_at) VALUES (?, ?, ?, ?)",
            (user_id, digest, len(content), now),
        )
    return {"hash": digest, "size": len(content), "stored": True}


def get_blob_bytes(
    conn: sqlite3.Connection, blobs_root: str, user_id: str, digest: str
) -> bytes:
    if not HASH_RE.match(digest):
        raise SyncError(400, "invalid_hash", "blob hash 不合法")
    path = blob_path(blobs_root, user_id, digest)
    if not os.path.isfile(path):
        raise SyncError(404, "not_found", f"blob 不存在: {digest}")
    with open(path, "rb") as fh:
        data = fh.read()
    if sha256_bytes(data) != digest:
        raise SyncError(500, "corrupt_blob", "blob 内容损坏")
    return data


def missing_blobs(
    conn: sqlite3.Connection, blobs_root: str, user_id: str, hashes: list[str]
) -> list[str]:
    missing: list[str] = []
    for h in hashes:
        if not HASH_RE.match(h):
            raise SyncError(400, "invalid_hash", f"非法 hash: {h}")
        row = conn.execute(
            "SELECT 1 FROM sync_blobs WHERE user_id = ? AND hash = ?",
            (user_id, h),
        ).fetchone()
        path = blob_path(blobs_root, user_id, h)
        if row is None or not os.path.isfile(path):
            missing.append(h)
    return missing


def count_commits(conn: sqlite3.Connection, user_id: str) -> int:
    row = conn.execute(
        "SELECT COUNT(*) AS n FROM sync_commits WHERE user_id = ?",
        (user_id,),
    ).fetchone()
    return int(row["n"] if row is not None else 0)


def get_head(conn: sqlite3.Connection, user_id: str) -> Optional[dict[str, Any]]:
    row = conn.execute(
        "SELECT commit_id FROM sync_heads WHERE user_id = ?", (user_id,)
    ).fetchone()
    if row is None:
        return None
    return get_commit(conn, user_id, row["commit_id"])


def get_commit(conn: sqlite3.Connection, user_id: str, commit_id: str) -> dict[str, Any]:
    row = conn.execute(
        "SELECT id, user_id, parent_id, message, created_at, entry_count, tree_digest "
        "FROM sync_commits WHERE id = ? AND user_id = ?",
        (commit_id, user_id),
    ).fetchone()
    if row is None:
        raise SyncError(404, "not_found", f"commit 不存在: {commit_id}")
    return {
        "id": row["id"],
        "parentId": row["parent_id"],
        "message": row["message"],
        "createdAt": row["created_at"],
        "entryCount": row["entry_count"],
        "treeDigest": row["tree_digest"],
    }


def list_history(conn: sqlite3.Connection, user_id: str, limit: int = 20) -> list[dict[str, Any]]:
    limit = max(1, min(limit, 100))
    rows = conn.execute(
        "SELECT id, parent_id, message, created_at, entry_count, tree_digest "
        "FROM sync_commits WHERE user_id = ? ORDER BY created_at DESC LIMIT ?",
        (user_id, limit),
    ).fetchall()
    return [
        {
            "id": r["id"],
            "parentId": r["parent_id"],
            "message": r["message"],
            "createdAt": r["created_at"],
            "entryCount": r["entry_count"],
            "treeDigest": r["tree_digest"],
        }
        for r in rows
    ]


def list_tree_page(
    conn: sqlite3.Connection,
    user_id: str,
    commit_id: str,
    limit: int,
    cursor: str,
) -> dict[str, Any]:
    get_commit(conn, user_id, commit_id)  # authz + exists
    limit = max(1, min(limit or DEFAULT_PAGE, MAX_PAGE))
    cursor = cursor or ""
    rows = conn.execute(
        "SELECT path, blob_hash, size FROM sync_tree_entries "
        "WHERE commit_id = ? AND path > ? ORDER BY path ASC LIMIT ?",
        (commit_id, cursor, limit + 1),
    ).fetchall()
    more = len(rows) > limit
    page = rows[:limit]
    next_cursor = page[-1]["path"] if more and page else None
    return {
        "commitId": commit_id,
        "entries": [
            {"path": r["path"], "blobHash": r["blob_hash"], "size": r["size"]} for r in page
        ],
        "nextCursor": next_cursor,
        "hasMore": more,
    }


def create_commit(
    conn: sqlite3.Connection,
    blobs_root: str,
    user_id: str,
    parent_id: Optional[str],
    message: str,
    entries: list[dict[str, Any]],
    now: int,
    normalize_path,
) -> dict[str, Any]:
    if len(entries) > MAX_COMMIT_ENTRIES:
        raise SyncError(400, "too_many_entries", "单次提交文件过多")
    head = conn.execute(
        "SELECT commit_id FROM sync_heads WHERE user_id = ?", (user_id,)
    ).fetchone()
    current = head["commit_id"] if head else None
    if (parent_id or None) != (current or None):
        raise SyncError(
            409,
            "not_fast_forward",
            f"父提交不是当前 HEAD（期望 {current or 'null'}）",
        )

    cleaned: list[tuple[str, str, int]] = []
    seen_paths: set[str] = set()
    for raw in entries:
        path = normalize_path(str(raw.get("path", "")))
        blob_hash = str(raw.get("blobHash") or raw.get("blob_hash") or "").lower()
        size = int(raw.get("size") or 0)
        if path in seen_paths:
            raise SyncError(400, "duplicate_path", f"重复路径: {path}")
        seen_paths.add(path)
        if not HASH_RE.match(blob_hash):
            raise SyncError(400, "invalid_hash", f"非法 blobHash: {blob_hash}")
        if size < 0:
            raise SyncError(400, "invalid_size", f"非法 size: {path}")
        # blob must exist for this user
        if not os.path.isfile(blob_path(blobs_root, user_id, blob_hash)):
            raise SyncError(400, "missing_blob", f"缺少 blob: {blob_hash} ({path})")
        cleaned.append((path, blob_hash, size))

    cleaned.sort(key=lambda x: x[0])
    tree_payload = "\n".join(f"{p}\t{h}\t{s}" for p, h, s in cleaned).encode("utf-8")
    tree_digest = sha256_bytes(tree_payload)
    commit_payload = json.dumps(
        {
            "userId": user_id,
            "parentId": parent_id,
            "message": message or "",
            "createdAt": now,
            "treeDigest": tree_digest,
        },
        ensure_ascii=False,
        separators=(",", ":"),
    ).encode("utf-8")
    commit_id = sha256_bytes(commit_payload)

    conn.execute(
        "INSERT INTO sync_commits(id, user_id, parent_id, message, created_at, entry_count, tree_digest) "
        "VALUES (?, ?, ?, ?, ?, ?, ?)",
        (commit_id, user_id, parent_id, message or "", now, len(cleaned), tree_digest),
    )
    conn.executemany(
        "INSERT INTO sync_tree_entries(commit_id, path, blob_hash, size) VALUES (?, ?, ?, ?)",
        [(commit_id, p, h, s) for p, h, s in cleaned],
    )
    conn.execute(
        "INSERT INTO sync_heads(user_id, commit_id) VALUES (?, ?) "
        "ON CONFLICT(user_id) DO UPDATE SET commit_id = excluded.commit_id",
        (user_id, commit_id),
    )
    pruned = prune_file_versions(conn, user_id, now)
    return {
        "id": commit_id,
        "parentId": parent_id,
        "message": message or "",
        "createdAt": now,
        "entryCount": len(cleaned),
        "treeDigest": tree_digest,
        "prunedBlobs": pruned,
    }


def prune_file_versions(conn: sqlite3.Connection, user_id: str, now: int) -> list[str]:
    """Drop historical file copies beyond 10 versions or older than 6 months.

    The current HEAD tree is kept intact. A version is one distinct blob for a
    path. Returns blob hashes that are no longer referenced and can be unlinked
    after the surrounding transaction commits.
    """
    head = conn.execute(
        "SELECT commit_id FROM sync_heads WHERE user_id = ?", (user_id,)
    ).fetchone()
    head_id = head["commit_id"] if head else None
    rows = conn.execute(
        "SELECT e.commit_id AS commit_id, e.path AS path, e.blob_hash AS blob_hash, "
        "c.created_at AS created_at "
        "FROM sync_tree_entries e "
        "JOIN sync_commits c ON c.id = e.commit_id "
        "WHERE c.user_id = ?",
        (user_id,),
    ).fetchall()
    newest: dict[tuple[str, str], tuple[int, str]] = {}
    head_hash: dict[str, str] = {}
    for row in rows:
        key = (row["path"], row["blob_hash"])
        prev = newest.get(key)
        if prev is None or int(row["created_at"]) >= prev[0]:
            newest[key] = (int(row["created_at"]), row["commit_id"])
        if head_id is not None and row["commit_id"] == head_id:
            head_hash[row["path"]] = row["blob_hash"]

    by_path: dict[str, list[tuple[int, str, str]]] = {}
    for (path, blob), (created_at, commit_id) in newest.items():
        by_path.setdefault(path, []).append((created_at, blob, commit_id))

    keep: set[tuple[str, str]] = set()
    if head_id is not None:
        for row in rows:
            if row["commit_id"] == head_id:
                keep.add((row["commit_id"], row["path"]))

    for path, versions in by_path.items():
        versions.sort(key=lambda item: item[0], reverse=True)
        current = head_hash.get(path)
        kept = 0
        for created_at, blob, commit_id in versions:
            is_current = current is not None and blob == current
            if is_current:
                kept += 1
                continue
            if kept >= KEEP_FILE_VERSIONS:
                break
            if now - created_at > FILE_VERSION_MAX_AGE_SECONDS:
                continue
            keep.add((commit_id, path))
            kept += 1

    conn.execute(
        "CREATE TEMP TABLE IF NOT EXISTS keep_tree ("
        "commit_id TEXT NOT NULL, path TEXT NOT NULL, PRIMARY KEY (commit_id, path))"
    )
    conn.execute("DELETE FROM keep_tree")
    if keep:
        conn.executemany(
            "INSERT INTO keep_tree(commit_id, path) VALUES (?, ?)", list(keep)
        )
    conn.execute(
        "DELETE FROM sync_tree_entries WHERE commit_id IN ("
        "SELECT id FROM sync_commits WHERE user_id = ?"
        ") AND NOT EXISTS ("
        "SELECT 1 FROM keep_tree k "
        "WHERE k.commit_id = sync_tree_entries.commit_id AND k.path = sync_tree_entries.path"
        ")",
        (user_id,),
    )
    conn.execute(
        "UPDATE sync_commits SET entry_count = ("
        "SELECT COUNT(*) FROM sync_tree_entries e WHERE e.commit_id = sync_commits.id"
        ") WHERE user_id = ?",
        (user_id,),
    )
    if head_id is None:
        conn.execute("DELETE FROM sync_commits WHERE user_id = ? AND entry_count = 0", (user_id,))
    else:
        conn.execute(
            "DELETE FROM sync_commits WHERE user_id = ? AND entry_count = 0 AND id <> ?",
            (user_id, head_id),
        )
    orphan_rows = conn.execute(
        "SELECT hash FROM sync_blobs WHERE user_id = ? AND hash NOT IN ("
        "SELECT e.blob_hash FROM sync_tree_entries e "
        "JOIN sync_commits c ON c.id = e.commit_id WHERE c.user_id = ?"
        ")",
        (user_id, user_id),
    ).fetchall()
    orphans = [row["hash"] for row in orphan_rows]
    if orphans:
        conn.executemany(
            "DELETE FROM sync_blobs WHERE user_id = ? AND hash = ?",
            [(user_id, digest) for digest in orphans],
        )
    return orphans


def delete_blob_files(blobs_root: str, user_id: str, digests: list[str]) -> None:
    for digest in digests:
        if not HASH_RE.match(digest):
            continue
        path = blob_path(blobs_root, user_id, digest)
        try:
            os.remove(path)
        except OSError:
            pass


def materialize_commit(
    conn: sqlite3.Connection,
    blobs_root: str,
    files_root_user: str,
    user_id: str,
    commit_id: str,
    normalize_path,
) -> int:
    """Checkout commit into FILES_ROOT/<user_id>/ for legacy /api/files compatibility."""
    get_commit(conn, user_id, commit_id)
    rows = conn.execute(
        "SELECT path, blob_hash FROM sync_tree_entries WHERE commit_id = ? ORDER BY path",
        (commit_id,),
    ).fetchall()
    os.makedirs(files_root_user, exist_ok=True)
    wanted: set[str] = set()
    for row in rows:
        path = normalize_path(row["path"])
        wanted.add(path)
        data = get_blob_bytes(conn, blobs_root, user_id, row["blob_hash"])
        full = os.path.join(files_root_user, *path.split("/"))
        parent = os.path.dirname(full)
        os.makedirs(parent, exist_ok=True)
        tmp = full + ".tmp"
        with open(tmp, "wb") as fh:
            fh.write(data)
        os.replace(tmp, full)

    # remove files not in tree (best-effort; skip ignored dirs)
    for dirpath, dirnames, filenames in os.walk(files_root_user):
        dirnames[:] = [
            d
            for d in dirnames
            if d not in {".git", ".svn", ".hg", ".jj", "_data", ".data", ".Twigmark", "__MACOSX", "__pycache__"}
        ]
        rel_dir = os.path.relpath(dirpath, files_root_user)
        for name in filenames:
            rel = name if rel_dir == "." else f"{rel_dir.replace(os.sep, '/')}/{name}"
            if rel not in wanted:
                try:
                    os.remove(os.path.join(dirpath, name))
                except OSError:
                    pass
    return len(wanted)


def parse_query(path_with_query: str) -> dict[str, list[str]]:
    return parse_qs(urlparse(path_with_query).query)
