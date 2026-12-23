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
import re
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
        CREATE TABLE IF NOT EXISTS sync_live (
            user_id TEXT PRIMARY KEY,
            revision INTEGER NOT NULL,
            updated_at INTEGER NOT NULL,
            checkpoint_revision INTEGER NOT NULL DEFAULT 0
        );
        CREATE TABLE IF NOT EXISTS sync_live_entries (
            user_id TEXT NOT NULL,
            path TEXT NOT NULL,
            blob_hash TEXT NOT NULL,
            size INTEGER NOT NULL,
            PRIMARY KEY (user_id, path)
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


def ensure_live(conn: sqlite3.Connection, user_id: str, now: int) -> int:
    """Make sure the mutable current tree exists. Returns its revision."""
    row = conn.execute(
        "SELECT revision FROM sync_live WHERE user_id = ?", (user_id,)
    ).fetchone()
    if row is not None:
        return int(row["revision"])
    head = conn.execute(
        "SELECT commit_id FROM sync_heads WHERE user_id = ?", (user_id,)
    ).fetchone()
    revision = 1 if head is not None else 0
    conn.execute(
        "INSERT INTO sync_live(user_id, revision, updated_at, checkpoint_revision) VALUES (?, ?, ?, ?)",
        (user_id, revision, now, revision),
    )
    if head is not None:
        conn.execute(
            "INSERT INTO sync_live_entries(user_id, path, blob_hash, size) "
            "SELECT ?, path, blob_hash, size FROM sync_tree_entries WHERE commit_id = ?",
            (user_id, head["commit_id"]),
        )
    return revision


def live_state(conn: sqlite3.Connection, user_id: str, now: int) -> dict[str, Any]:
    revision = ensure_live(conn, user_id, now)
    row = conn.execute(
        "SELECT revision, updated_at, checkpoint_revision FROM sync_live WHERE user_id = ?",
        (user_id,),
    ).fetchone()
    return {
        "revision": int(row["revision"]) if row is not None else revision,
        "updatedAt": int(row["updated_at"]) if row is not None else now,
        "checkpointRevision": int(row["checkpoint_revision"]) if row is not None else revision,
    }


def list_live_tree_page(
    conn: sqlite3.Connection,
    user_id: str,
    now: int,
    limit: int,
    cursor: str,
) -> dict[str, Any]:
    revision = ensure_live(conn, user_id, now)
    limit = max(1, min(limit or DEFAULT_PAGE, MAX_PAGE))
    cursor = cursor or ""
    rows = conn.execute(
        "SELECT path, blob_hash, size FROM sync_live_entries "
        "WHERE user_id = ? AND path > ? ORDER BY path ASC LIMIT ?",
        (user_id, cursor, limit + 1),
    ).fetchall()
    more = len(rows) > limit
    page = rows[:limit]
    next_cursor = page[-1]["path"] if more and page else None
    return {
        "revision": revision,
        "entries": [
            {"path": r["path"], "blobHash": r["blob_hash"], "size": r["size"]} for r in page
        ],
        "nextCursor": next_cursor,
        "hasMore": more,
    }


def apply_live_changes(
    conn: sqlite3.Connection,
    blobs_root: str,
    user_id: str,
    base_revision: int,
    changes: list[dict[str, Any]],
    now: int,
    normalize_path,
) -> dict[str, Any]:
    """Update only the changed paths in the current tree. Does not create a version."""
    current = ensure_live(conn, user_id, now)
    if int(base_revision) != current:
        raise SyncError(
            409,
            "revision_conflict",
            f"当前内容编号已变化（期望 {current}）",
        )
    if len(changes) > MAX_COMMIT_ENTRIES:
        raise SyncError(400, "too_many_entries", "单次更新文件过多")
    touched: list[str] = []
    deleted: list[str] = []
    for raw in changes:
        path = normalize_path(str(raw.get("path", "")))
        if raw.get("deleted") is True or str(raw.get("deleted") or "").lower() == "true":
            conn.execute(
                "DELETE FROM sync_live_entries WHERE user_id = ? AND path = ?",
                (user_id, path),
            )
            deleted.append(path)
            continue
        blob_hash = str(raw.get("blobHash") or raw.get("blob_hash") or "").lower()
        size = int(raw.get("size") or 0)
        if not HASH_RE.match(blob_hash):
            raise SyncError(400, "invalid_hash", f"非法 blobHash: {path}")
        if size < 0:
            raise SyncError(400, "invalid_size", f"非法 size: {path}")
        if not os.path.isfile(blob_path(blobs_root, user_id, blob_hash)):
            raise SyncError(400, "missing_blob", f"缺少 blob: {blob_hash} ({path})")
        conn.execute(
            "INSERT INTO sync_live_entries(user_id, path, blob_hash, size) VALUES (?, ?, ?, ?) "
            "ON CONFLICT(user_id, path) DO UPDATE SET blob_hash = excluded.blob_hash, size = excluded.size",
            (user_id, path, blob_hash, size),
        )
        touched.append(path)
    revision = current + 1
    conn.execute(
        "UPDATE sync_live SET revision = ?, updated_at = ? WHERE user_id = ?",
        (revision, now, user_id),
    )
    return {"revision": revision, "updated": touched, "deleted": deleted}


def live_commit_entries(conn: sqlite3.Connection, user_id: str, now: int) -> list[dict[str, Any]]:
    ensure_live(conn, user_id, now)
    rows = conn.execute(
        "SELECT path, blob_hash, size FROM sync_live_entries WHERE user_id = ? ORDER BY path",
        (user_id,),
    ).fetchall()
    return [
        {"path": r["path"], "blobHash": r["blob_hash"], "size": r["size"]} for r in rows
    ]


def publish_live_tree(
    conn: sqlite3.Connection,
    blobs_root: str,
    user_id: str,
    current: dict[str, tuple[str, int]],
    blobs: dict[str, bytes],
    now: int,
) -> dict[str, Any]:
    """Replace the live tree with ``current`` and bump the revision. No history version."""
    ensure_live(conn, user_id, now)
    previous = {
        row["path"]: (row["blob_hash"], int(row["size"]))
        for row in conn.execute(
            "SELECT path, blob_hash, size FROM sync_live_entries WHERE user_id = ?",
            (user_id,),
        ).fetchall()
    }
    updated: list[str] = []
    deleted: list[str] = []
    for path, (digest, size) in current.items():
        old = previous.get(path)
        if old is not None and old[0] == digest and old[1] == size:
            continue
        data = blobs.get(path)
        if data is None:
            raise SyncError(400, "missing_blob", f"缺少内容: {path}")
        put_blob(conn, blobs_root, user_id, digest, data, now)
        conn.execute(
            "INSERT INTO sync_live_entries(user_id, path, blob_hash, size) VALUES (?, ?, ?, ?) "
            "ON CONFLICT(user_id, path) DO UPDATE SET blob_hash = excluded.blob_hash, size = excluded.size",
            (user_id, path, digest, size),
        )
        updated.append(path)
    for path in previous:
        if path not in current:
            conn.execute(
                "DELETE FROM sync_live_entries WHERE user_id = ? AND path = ?",
                (user_id, path),
            )
            deleted.append(path)
    if not updated and not deleted:
        row = conn.execute(
            "SELECT revision FROM sync_live WHERE user_id = ?", (user_id,)
        ).fetchone()
        return {"revision": int(row["revision"]) if row is not None else 0, "updated": [], "deleted": [], "changed": False}
    revision = int(
        conn.execute("SELECT revision FROM sync_live WHERE user_id = ?", (user_id,)).fetchone()["revision"]
    ) + 1
    conn.execute(
        "UPDATE sync_live SET revision = ?, updated_at = ? WHERE user_id = ?",
        (revision, now, user_id),
    )
    return {"revision": revision, "updated": updated, "deleted": deleted, "changed": True}


def mark_checkpoint(conn: sqlite3.Connection, user_id: str, revision: int) -> None:
    conn.execute(
        "UPDATE sync_live SET checkpoint_revision = ? WHERE user_id = ?",
        (revision, user_id),
    )


def replace_live_from_commit(
    conn: sqlite3.Connection, user_id: str, commit_id: str, now: int
) -> int:
    """Old full commits still replace the current tree, and bump the content revision."""
    ensure_live(conn, user_id, now)
    conn.execute("DELETE FROM sync_live_entries WHERE user_id = ?", (user_id,))
    conn.execute(
        "INSERT INTO sync_live_entries(user_id, path, blob_hash, size) "
        "SELECT ?, path, blob_hash, size FROM sync_tree_entries WHERE commit_id = ?",
        (user_id, commit_id),
    )
    row = conn.execute(
        "SELECT revision FROM sync_live WHERE user_id = ?", (user_id,)
    ).fetchone()
    revision = int(row["revision"]) + 1
    conn.execute(
        "UPDATE sync_live SET revision = ?, updated_at = ?, checkpoint_revision = ? WHERE user_id = ?",
        (revision, now, revision, user_id),
    )
    return revision


def materialize_live_changes(
    conn: sqlite3.Connection,
    blobs_root: str,
    files_root_user: str,
    user_id: str,
    updated: list[str],
    deleted: list[str],
    normalize_path,
) -> None:
    os.makedirs(files_root_user, exist_ok=True)
    for path in updated:
        rel = normalize_path(path)
        row = conn.execute(
            "SELECT blob_hash FROM sync_live_entries WHERE user_id = ? AND path = ?",
            (user_id, rel),
        ).fetchone()
        if row is None:
            continue
        data = get_blob_bytes(conn, blobs_root, user_id, row["blob_hash"])
        full = os.path.join(files_root_user, *rel.split("/"))
        parent = os.path.dirname(full)
        os.makedirs(parent, exist_ok=True)
        tmp = full + ".tmp"
        with open(tmp, "wb") as fh:
            fh.write(data)
        os.replace(tmp, full)
    for path in deleted:
        rel = normalize_path(path)
        full = os.path.join(files_root_user, *rel.split("/"))
        try:
            os.remove(full)
        except OSError:
            pass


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
    refresh_live: bool = True,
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
    if refresh_live:
        replace_live_from_commit(conn, user_id, commit_id, now)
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
    """Drop blob bytes that no commit tree still references.

    Commit trees stay complete. A client uses the commit it last synced as the
    three-way merge base, so an old tree must still list every path. Returns
    blob hashes that are no longer referenced and can be unlinked after the
    surrounding transaction commits.
    """
    orphan_rows = conn.execute(
        "SELECT hash FROM sync_blobs WHERE user_id = ? AND hash NOT IN ("
        "SELECT e.blob_hash FROM sync_tree_entries e "
        "JOIN sync_commits c ON c.id = e.commit_id WHERE c.user_id = ? "
        "UNION SELECT blob_hash FROM sync_live_entries WHERE user_id = ?"
        ")",
        (user_id, user_id, user_id),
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


def list_file_versions(
    conn: sqlite3.Connection, user_id: str, path: str, limit: int = 40
) -> list[dict[str, Any]]:
    """Commits where this path appeared, changed, or disappeared. Newest first."""
    limit = max(1, min(limit, 100))
    rows = conn.execute(
        "SELECT c.id, c.message, c.created_at, e.blob_hash, e.size "
        "FROM sync_commits c "
        "LEFT JOIN sync_tree_entries e ON e.commit_id = c.id AND e.path = ? "
        "WHERE c.user_id = ? ORDER BY c.created_at DESC, c.id DESC",
        (path, user_id),
    ).fetchall()
    versions: list[dict[str, Any]] = []
    newer_hash = object()
    for row in rows:
        blob = row["blob_hash"]
        if blob == newer_hash:
            continue
        if newer_hash is not None or blob is not None:
            versions.append(
                {
                    "commitId": row["id"],
                    "message": row["message"],
                    "createdAt": row["created_at"],
                    "blobHash": blob,
                    "size": row["size"] if blob else 0,
                    "present": blob is not None,
                }
            )
        newer_hash = blob
        if len(versions) >= limit:
            break
    return versions


def file_blob_at(conn: sqlite3.Connection, user_id: str, commit_id: str, path: str) -> Optional[str]:
    get_commit(conn, user_id, commit_id)
    row = conn.execute(
        "SELECT blob_hash FROM sync_tree_entries WHERE commit_id = ? AND path = ?",
        (commit_id, path),
    ).fetchone()
    return None if row is None else str(row["blob_hash"])


def commit_changes(
    conn: sqlite3.Connection, user_id: str, commit_id: str, blobs_root: str | None = None
) -> dict[str, Any]:
    commit = get_commit(conn, user_id, commit_id)
    newer = {
        row["path"]: row["blob_hash"]
        for row in conn.execute(
            "SELECT path, blob_hash FROM sync_tree_entries WHERE commit_id = ?",
            (commit_id,),
        )
    }
    older: dict[str, str] = {}
    if commit["parentId"]:
        older = {
            row["path"]: row["blob_hash"]
            for row in conn.execute(
                "SELECT path, blob_hash FROM sync_tree_entries WHERE commit_id = ?",
                (commit["parentId"],),
            )
        }
    added = []
    modified = []
    deleted = []
    for path, digest in newer.items():
        before = older.get(path)
        if before is None:
            added.append(path)
        elif before != digest:
            modified.append(path)
    for path in older:
        if path not in newer:
            deleted.append(path)
    renamed, added, deleted, modified = _fold_renames(
        added, deleted, modified, older, newer, blobs_root, user_id
    )
    added.sort()
    modified.sort()
    deleted.sort()
    renamed.sort(key=lambda item: (item["from"], item["to"]))
    return {
        "commit": commit,
        "added": added,
        "modified": modified,
        "deleted": deleted,
        "renamed": renamed,
        "changed": len(added) + len(modified) + len(deleted) + len(renamed),
    }


def _fold_renames(added, deleted, modified, older, newer, blobs_root=None, user_id=None):
    deleted_left = set(deleted)
    added_left = set(added)
    renamed = []
    for old_dir, new_dir in _directory_renames(deleted_left, added_left, older, newer):
        renamed.append({"from": old_dir, "to": new_dir, "directory": True})
        deleted_left = {path for path in deleted_left if not path.startswith(old_dir + "/")}
        added_left = {path for path in added_left if not path.startswith(new_dir + "/")}
        prefix = new_dir + "/"
        for path, digest in newer.items():
            if not path.startswith(prefix):
                continue
            old_path = old_dir + path[len(new_dir):]
            before = older.get(old_path)
            if before is not None and before != digest and path not in modified:
                modified.append(path)
    _pair_file_renames(renamed, deleted_left, added_left, older, newer)
    _pair_similar_renames(renamed, deleted_left, added_left, older, newer, blobs_root, user_id)
    return renamed, sorted(added_left), sorted(deleted_left), modified


def _directory_renames(deleted, added, older, newer):
    candidates = set()
    for path in deleted:
        parent = path.rsplit("/", 1)[0] if "/" in path else ""
        while parent:
            candidates.add(parent)
            parent = parent.rsplit("/", 1)[0] if "/" in parent else ""
    chosen = []
    for old_dir in sorted(candidates, key=len):
        if any(old_dir == item[0] or old_dir.startswith(item[0] + "/") for item in chosen):
            continue
        new_dir = _matching_new_dir(old_dir, deleted, added, older, newer)
        if new_dir:
            chosen.append((old_dir, new_dir))
    return chosen


def _matching_new_dir(old_dir, deleted, added, older, newer):
    if _has_under(newer, old_dir):
        return None
    old_rels = _relative_paths(deleted, old_dir)
    if not old_rels or old_rels != _relative_paths(_keys_under(older, old_dir), old_dir):
        return None
    found = None
    for path in added:
        rel = _longest_rel(path, old_rels)
        if rel is None:
            continue
        candidate = path[: -(len(rel) + 1)]
        if not candidate or candidate == old_dir or _has_under(older, candidate):
            continue
        if old_rels != _relative_paths(_keys_under(newer, candidate), candidate):
            continue
        if old_rels != _relative_paths(added, candidate):
            continue
        if found is not None and found != candidate:
            return None
        found = candidate
    return found


def _pair_file_renames(renamed, deleted_left, added_left, older, newer):
    used = set()
    for old_path in list(deleted_left):
        signature = older.get(old_path) or ""
        if not signature:
            continue
        match = _unique_added(added_left, used, newer, signature, old_path.rsplit("/", 1)[-1])
        if match is None:
            match = _unique_added(added_left, used, newer, signature, None)
        if match is None:
            continue
        used.add(match)
        deleted_left.remove(old_path)
        added_left.remove(match)
        renamed.append({"from": old_path, "to": match, "directory": False})


def _pair_similar_renames(renamed, deleted_left, added_left, older, newer, blobs_root, user_id):
    if not blobs_root or not user_id:
        return
    used = set()
    for old_path in list(deleted_left):
        before = _read_blob(blobs_root, user_id, older.get(old_path))
        match = None
        matches = 0
        for new_path in list(added_left):
            if new_path in used or _ext(old_path) != _ext(new_path):
                continue
            after = _read_blob(blobs_root, user_id, newer.get(new_path))
            if not _similar_rename(old_path, new_path, before, after):
                continue
            matches += 1
            match = new_path
            if matches > 1:
                break
        if matches != 1 or match is None:
            continue
        used.add(match)
        deleted_left.remove(old_path)
        added_left.remove(match)
        renamed.append({"from": old_path, "to": match, "directory": False})


def _similar_rename(old_path, new_path, before, after):
    if not before or not after:
        return False
    if before == after:
        return True
    if not old_path.lower().endswith(".mm") or not new_path.lower().endswith(".mm"):
        return False
    old_ids = set(re.findall(br'ID="([^"]+)"', before))
    new_ids = set(re.findall(br'ID="([^"]+)"', after))
    if not old_ids or not new_ids:
        return False
    overlap = len(old_ids & new_ids)
    smaller = min(len(old_ids), len(new_ids))
    return overlap > 0 and overlap * 5 >= smaller * 3


def _read_blob(blobs_root, user_id, digest):
    if not digest:
        return None
    path = blob_path(blobs_root, user_id, digest)
    try:
        with open(path, "rb") as fh:
            data = fh.read(2 * 1024 * 1024 + 1)
    except OSError:
        return None
    if len(data) > 2 * 1024 * 1024:
        return None
    return data


def _ext(path):
    name = path.rsplit("/", 1)[-1].lower()
    dot = name.rfind(".")
    return "" if dot < 0 else name[dot:]


def _unique_added(added, used, newer, signature, file_name):
    found = None
    for path in added:
        if path in used or newer.get(path) != signature:
            continue
        if file_name is not None and path.rsplit("/", 1)[-1] != file_name:
            continue
        if found is not None:
            return None
        found = path
    return found


def _relative_paths(paths, directory):
    prefix = directory + "/"
    return {path[len(prefix):] for path in paths if path.startswith(prefix)}


def _keys_under(mapping, directory):
    prefix = directory + "/"
    return {path for path in mapping if path.startswith(prefix)}


def _has_under(mapping, directory):
    prefix = directory + "/"
    return any(path.startswith(prefix) for path in mapping)


def _longest_rel(path, rels):
    found = None
    for rel in rels:
        if path.endswith("/" + rel) and (found is None or len(rel) > len(found)):
            found = rel
    return found


def parse_query(path_with_query: str) -> dict[str, list[str]]:
    return parse_qs(urlparse(path_with_query).query)
