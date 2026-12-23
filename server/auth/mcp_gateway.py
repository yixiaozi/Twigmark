"""MCP endpoint for the synced Twigmark library.

POST /mcp
  Authorization: Bearer tm_… (login) or tmk_… (a token you created)
  Authorization: Basic base64(username:password)

Speaks MCP JSON-RPC (protocol 2024-11-05). Tools read and write the
account's synced files, including a text search inside .mm nodes.
"""

from __future__ import annotations

import base64
import json
import os
import re
import threading
import urllib.error
import urllib.request
from typing import Any, Optional

JAVA_MCP_URL = os.environ.get("TWIGMARK_JAVA_MCP", "http://127.0.0.1:7720/mcp")
JAVA_MCP_KEY_FILE = os.environ.get("TWIGMARK_JAVA_MCP_KEY", "/data/twigmark/auth/java-mcp.key")
GATEWAY_SECRET_FILE = os.environ.get(
    "TWIGMARK_MCP_GATEWAY_SECRET", "/data/twigmark/auth/mcp-gateway.secret"
)
_JAVA_LOCK = threading.Lock()

MAX_READ_BYTES = 200_000
MAX_LIST = 500
MAX_SEARCH_FILES = 40
MAX_MM_BYTES = 2_000_000

TEXT_ATTR = re.compile(r'\bTEXT="([^"]*)"')
ID_ATTR = re.compile(r'\bID="([^"]*)"')

TOOLS = [
    {
        "name": "list_directory",
        "description": "列出已同步资料库里某个文件夹的子文件夹和文件。path 为空表示根目录。",
        "inputSchema": {
            "type": "object",
            "properties": {"path": {"type": "string", "description": "相对路径，根目录用空字符串"}},
        },
    },
    {
        "name": "read_text_file",
        "description": "读取一个已同步的文本文件。超过 200KB 会截断。",
        "inputSchema": {
            "type": "object",
            "properties": {"path": {"type": "string"}},
            "required": ["path"],
        },
    },
    {
        "name": "search_files",
        "description": "按路径关键字查找已同步的文件。",
        "inputSchema": {
            "type": "object",
            "properties": {
                "query": {"type": "string"},
                "limit": {"type": "integer"},
            },
            "required": ["query"],
        },
    },
    {
        "name": "search_nodes",
        "description": "在已同步的 .mm 导图里按节点文字搜索，返回导图路径、节点 ID 和文字。",
        "inputSchema": {
            "type": "object",
            "properties": {
                "query": {"type": "string"},
                "path": {"type": "string", "description": "只搜这个目录，可空"},
                "limit": {"type": "integer"},
            },
            "required": ["query"],
        },
    },
    {
        "name": "write_text_file",
        "description": "把文本写入资料库并生成一次同步提交。桌面端下次拉取会得到这个文件。",
        "inputSchema": {
            "type": "object",
            "properties": {
                "path": {"type": "string"},
                "content": {"type": "string"},
                "message": {"type": "string"},
            },
            "required": ["path", "content"],
        },
    },
    {
        "name": "delete_file",
        "description": "从资料库删除一个文件并生成一次同步提交。桌面端下次拉取会删掉本机对应文件。",
        "inputSchema": {
            "type": "object",
            "properties": {"path": {"type": "string"}},
            "required": ["path"],
        },
    },
    {
        "name": "library_status",
        "description": "当前资料库的提交和文件数量。",
        "inputSchema": {"type": "object", "properties": {}},
    },
]


def public_info() -> dict[str, Any]:
    return {
        "ok": True,
        "name": "twigmark",
        "protocol": "mcp",
        "protocolVersion": "2024-11-05",
        "endpoint": "/mcp",
        "auth": [
            "Authorization: Bearer <登录令牌 tm_ 或自建令牌 tmk_>",
            "Authorization: Basic base64(用户名:密码)",
        ],
        "login": "POST /api/auth/login",
        "tokens": "登录网站账号页后可以创建或作废 MCP 令牌",
        "tools": "与桌面软件同一套 Java MCP 工具。请求只进入该账号自己的资料库。",
    }


def handle(auth, authorization: str, raw: bytes) -> tuple[int, Optional[dict[str, Any]]]:
    user = _user_from_authorization(auth, authorization)
    if not raw:
        return 202, None
    try:
        message = json.loads(raw.decode("utf-8"))
    except (UnicodeDecodeError, json.JSONDecodeError):
        return 400, _error(None, -32700, "JSON 无效")
    if isinstance(message, list):
        replies = []
        for item in message:
            reply = _one(auth, user, item)
            if reply is not None:
                replies.append(reply)
        if not replies:
            return 202, None
        return 200, {"batch": replies}
    reply = _one(auth, user, message)
    if reply is None:
        return 202, None
    return 200, reply


def _user_from_authorization(auth, authorization: str) -> dict[str, Any]:
    header = authorization or ""
    lower = header.lower()
    if lower.startswith("bearer "):
        return auth.resolve_access(header[7:].strip())
    if lower.startswith("basic "):
        try:
            decoded = base64.b64decode(header[6:].strip()).decode("utf-8")
        except Exception as exc:
            raise auth.ApiError(401, "unauthorized", "Basic 认证无法解析") from exc
        if ":" not in decoded:
            raise auth.ApiError(401, "unauthorized", "Basic 认证格式应为 用户名:密码")
        username, password = decoded.split(":", 1)
        return auth.authenticate_user(username, password)
    raise auth.ApiError(401, "unauthorized", "请使用 Bearer 令牌，或 Basic 用户名和密码")


def _one(auth, user: dict[str, Any], message: Any) -> Optional[dict[str, Any]]:
    if not isinstance(message, dict):
        return _error(None, -32600, "请求须为 JSON 对象")
    method = str(message.get("method") or "")
    msg_id = message.get("id", None)
    params = message.get("params") if isinstance(message.get("params"), dict) else {}
    if "id" not in message:
        return None
    try:
        return _forward(auth, user, message)
    except auth.ApiError as err:
        return _tool_error(msg_id, err.message)
    except Exception as exc:  # noqa: BLE001
        return _tool_error(msg_id, str(exc) or exc.__class__.__name__)


def _forward(auth, user: dict[str, Any], message: dict[str, Any]) -> dict[str, Any]:
    library = auth._user_dir(user["id"])
    state = os.path.join(library, ".data")
    os.makedirs(state, exist_ok=True)
    method = str(message.get("method") or "")
    before = _checkout_stamp(library) if method == "tools/call" else None
    body = json.dumps(message, ensure_ascii=False).encode("utf-8")
    request = urllib.request.Request(
        JAVA_MCP_URL,
        data=body,
        method="POST",
        headers={
            "Content-Type": "application/json; charset=utf-8",
            "Authorization": "Bearer " + _read_secret(JAVA_MCP_KEY_FILE),
            "X-Twigmark-Gateway": _read_secret(GATEWAY_SECRET_FILE),
            "X-Twigmark-Library": library,
            "X-Twigmark-Config": state,
        },
    )
    with _JAVA_LOCK:
        try:
            with urllib.request.urlopen(request, timeout=120) as response:
                raw = response.read()
        except urllib.error.HTTPError as err:
            detail = err.read().decode("utf-8", "replace")
            raise RuntimeError("Java MCP 返回 " + str(err.code) + " " + detail[:300]) from err
        except urllib.error.URLError as err:
            raise RuntimeError("Java MCP 没有启动") from err
        reply = json.loads(raw.decode("utf-8"))
        if before is not None and _checkout_stamp(library) != before:
            auth.commit_user_checkout(
                user["id"],
                "mcp " + str((message.get("params") or {}).get("name") or "tool"),
            )
    return reply


def _checkout_stamp(root: str) -> tuple:
    rows = []
    for dirpath, dirnames, filenames in os.walk(root):
        dirnames[:] = sorted(dirnames)
        for name in filenames:
            full = os.path.join(dirpath, name)
            try:
                st = os.stat(full)
            except OSError:
                continue
            rel = os.path.relpath(full, root).replace(os.sep, "/")
            rows.append((rel, int(st.st_mtime), int(st.st_size)))
    rows.sort()
    return tuple(rows)


def _read_secret(path: str) -> str:
    with open(path, "r", encoding="utf-8") as fh:
        value = fh.read().strip()
    if not value:
        raise RuntimeError("缺少 MCP 密钥文件")
    return value


def _initialize(params: dict[str, Any]) -> dict[str, Any]:
    requested = str(params.get("protocolVersion") or "")
    version = requested if requested in ("2024-11-05", "2025-03-26") else "2024-11-05"
    return {
        "protocolVersion": version,
        "capabilities": {"tools": {}},
        "serverInfo": {"name": "twigmark", "version": "1.0.0"},
            "instructions": "这是该账号已经同步到 Twigmark 网站的资料库。路径用相对路径。写入和删除只更新当前内容，不生成版本。桌面端会跟上，版本要等提交。",
    }


def _call(auth, user: dict[str, Any], params: dict[str, Any]) -> dict[str, Any]:
    name = str(params.get("name") or "")
    args = params.get("arguments") if isinstance(params.get("arguments"), dict) else {}
    if name == "list_directory":
        payload = _list_directory(auth, user["id"], str(args.get("path") or ""))
    elif name == "read_text_file":
        payload = _read_text(auth, user["id"], str(args.get("path") or ""))
    elif name == "search_files":
        payload = _search_files(auth, user["id"], str(args.get("query") or ""), _limit(args.get("limit"), 40))
    elif name == "search_nodes":
        payload = _search_nodes(
            auth,
            user["id"],
            str(args.get("query") or ""),
            str(args.get("path") or ""),
            _limit(args.get("limit"), 20),
        )
    elif name == "write_text_file":
        payload = _write_text(
            auth,
            user["id"],
            str(args.get("path") or ""),
            str(args.get("content") if args.get("content") is not None else ""),
            str(args.get("message") or "mcp write"),
        )
    elif name == "delete_file":
        payload = _delete(auth, user["id"], str(args.get("path") or ""))
    elif name == "library_status":
        payload = _status(auth, user["id"])
    else:
        raise auth.ApiError(400, "unknown_tool", "没有这个工具: " + name)
    return {
        "content": [{"type": "text", "text": json.dumps(payload, ensure_ascii=False)}],
        "isError": False,
    }


def _list_directory(auth, user_id: str, path: str) -> dict[str, Any]:
    folder = _clean_dir(path)
    prefix = folder + "/" if folder else ""
    dirs: dict[str, int] = {}
    files = []
    for item in auth.list_user_files(user_id):
        rel = item["path"]
        if folder and rel != folder and not rel.startswith(prefix):
            continue
        rest = rel[len(prefix):] if prefix else rel
        if "/" in rest:
            child = rest.split("/", 1)[0]
            dirs[child] = dirs.get(child, 0) + 1
            continue
        if not folder or rel.startswith(prefix):
            files.append(
                {
                    "name": item["name"],
                    "path": rel,
                    "size": item["size"],
                    "updatedAt": item["updatedAt"],
                }
            )
    folders = [{"name": name, "path": (prefix + name).strip("/"), "items": count} for name, count in sorted(dirs.items())]
    files.sort(key=lambda row: row["name"].lower())
    return {"path": folder, "folders": folders[:MAX_LIST], "files": files[:MAX_LIST]}


def _read_text(auth, user_id: str, path: str) -> dict[str, Any]:
    data = auth.read_user_file(user_id, path)
    clipped = data[:MAX_READ_BYTES]
    if b"\x00" in clipped[:4096]:
        return {"path": path, "binary": True, "size": len(data)}
    text = clipped.decode("utf-8", "replace")
    return {"path": path, "size": len(data), "truncated": len(data) > len(clipped), "text": text}


def _search_files(auth, user_id: str, query: str, limit: int) -> dict[str, Any]:
    needle = query.strip().lower()
    if not needle:
        raise ValueError("query 不能为空")
    hits = []
    for item in auth.list_user_files(user_id):
        if needle in item["path"].lower():
            hits.append({"path": item["path"], "size": item["size"], "updatedAt": item["updatedAt"]})
            if len(hits) >= limit:
                break
    return {"query": query, "matches": hits}


def _search_nodes(auth, user_id: str, query: str, folder: str, limit: int) -> dict[str, Any]:
    needle = query.strip()
    if not needle:
        raise ValueError("query 不能为空")
    root = auth._user_dir(user_id)
    prefix = _clean_dir(folder)
    matches = []
    scanned = 0
    for item in auth.list_user_files(user_id):
        rel = item["path"]
        if not rel.lower().endswith(".mm"):
            continue
        if prefix and rel != prefix and not rel.startswith(prefix + "/"):
            continue
        if item["size"] > MAX_MM_BYTES:
            continue
        full = os.path.join(root, *rel.split("/"))
        scanned += 1
        if scanned > 800:
            break
        try:
            with open(full, "r", encoding="utf-8", errors="replace") as fh:
                blob = fh.read(MAX_MM_BYTES)
        except OSError:
            continue
        if needle not in blob:
            continue
        for chunk in blob.split("<node"):
            if needle not in chunk:
                continue
            text_match = TEXT_ATTR.search(chunk)
            if text_match is None or needle not in text_match.group(1):
                continue
            id_match = ID_ATTR.search(chunk)
            matches.append(
                {
                    "path": rel,
                    "nodeId": id_match.group(1) if id_match else "",
                    "text": text_match.group(1)[:240],
                }
            )
            if len(matches) >= limit:
                return {"query": needle, "matches": matches}
        if len(matches) >= limit:
            break
    return {"query": needle, "matches": matches}


def _write_text(auth, user_id: str, path: str, content: str, message: str) -> dict[str, Any]:
    raw = content.encode("utf-8")
    if len(raw) > MAX_READ_BYTES:
        raise ValueError("单次写入不超过 200KB")
    published = auth.change_account_file_live(user_id, path, raw)
    return {"path": path, "revision": published.get("revision"), "changed": published.get("changed")}


def _delete(auth, user_id: str, path: str) -> dict[str, Any]:
    published = auth.change_account_file_live(user_id, path, None)
    return {"path": path, "revision": published.get("revision"), "deleted": True}


def _status(auth, user_id: str) -> dict[str, Any]:
    files = auth.list_user_files(user_id)
    head = None
    with auth._DB_LOCK:
        conn = auth._connect()
        try:
            auth.sync_store.ensure_sync_schema(conn)
            found = auth.sync_store.get_head(conn, user_id)
            if found:
                head = {"id": found["id"], "createdAt": found["createdAt"], "message": found["message"]}
        finally:
            conn.close()
    return {"files": len(files), "head": head}


def _clean_dir(path: str) -> str:
    text = (path or "").replace("\\", "/").strip().strip("/")
    if ".." in text.split("/"):
        raise ValueError("路径不能包含 ..")
    return text


def _limit(value: Any, default: int) -> int:
    try:
        number = int(value)
    except (TypeError, ValueError):
        number = default
    return max(1, min(number, MAX_SEARCH_FILES))


def _error(msg_id: Any, code: int, message: str) -> dict[str, Any]:
    return {"jsonrpc": "2.0", "id": msg_id, "error": {"code": code, "message": message}}


def _tool_error(msg_id: Any, message: str) -> dict[str, Any]:
    return {
        "jsonrpc": "2.0",
        "id": msg_id,
        "result": {
            "content": [{"type": "text", "text": message}],
            "isError": True,
        },
    }
