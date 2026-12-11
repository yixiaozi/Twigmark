#!/usr/bin/env python3
# -*- coding: utf-8 -*-
import json, socket, urllib.request, urllib.error
from pathlib import Path
from urllib.parse import urlparse

OUT = Path(r"E:\Develop\Docear-Desktop\_tmp_connector_results.json")
MAP = Path(r"E:\Twigmark\04信息技术\AI\AI Coding\Cursor\Cursor.mm")
URL = "http://127.0.0.1:7720/mcp"
TRACE = "20261210-connector-icons"
Q = "删除误加设置节点并测试连接器可用性打图标"

def mcp_call(method, params=None, req_id=1):
    data = json.dumps({"jsonrpc":"2.0","id":req_id,"method":method,"params":params or {}}).encode()
    req = urllib.request.Request(URL, data=data, headers={"Content-Type":"application/json","Accept":"application/json, text/event-stream"}, method="POST")
    with urllib.request.urlopen(req, timeout=60) as resp:
        raw = resp.read().decode("utf-8","replace")
    if raw.lstrip().startswith("{"):
        return json.loads(raw)
    result=None
    for line in raw.splitlines():
        if line.startswith("data:"):
            payload=line[5:].strip()
            if payload and payload!="[DONE]":
                result=json.loads(payload)
    if result is None:
        raise RuntimeError(raw[:300])
    return result

def tool(name, arguments, req_id=1):
    resp = mcp_call("tools/call", {"name":name,"arguments":arguments}, req_id=req_id)
    if "error" in resp:
        raise RuntimeError(json.dumps(resp["error"], ensure_ascii=False))
    result = resp.get("result")
    if isinstance(result, dict) and "content" in result:
        texts=[c.get("text") or "" for c in (result.get("content") or []) if isinstance(c,dict) and c.get("type")=="text"]
        joined="\n".join(texts).strip()
        if joined:
            try: return json.loads(joined)
            except json.JSONDecodeError: return {"_text":joined}
        return result
    return result

def audit(goal):
    return {"caller":"cursor-agent","traceId":TRACE,"questionSummary":Q,"operationGoal":goal}

def tcp_ok(host, port, timeout=3.0):
    try:
        with socket.create_connection((host, port), timeout=timeout):
            return True
    except OSError:
        return False

def http_probe(url, timeout=10.0):
    p = urlparse(url)
    host = p.hostname or ""
    port = p.port or (443 if p.scheme=="https" else 80)
    if not host:
        return False, "bad url"
    if not tcp_ok(host, port, timeout=min(timeout,4.0)):
        return False, f"tcp fail {host}:{port}"
    body = json.dumps({"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2024-11-05","capabilities":{},"clientInfo":{"name":"check","version":"1"}}}).encode()
    headers={"Content-Type":"application/json","Accept":"application/json, text/event-stream","User-Agent":"check/1"}
    try:
        req=urllib.request.Request(url,data=body,headers=headers,method="POST")
        with urllib.request.urlopen(req,timeout=timeout) as resp:
            resp.read(100)
            return True, f"POST {resp.status}"
    except urllib.error.HTTPError as e:
        if e.code < 500:
            return True, f"HTTP {e.code} (up)"
        return False, f"HTTP {e.code}"
    except Exception as e:
        try:
            req=urllib.request.Request(url,headers={"User-Agent":"check/1","Accept":"*/*"},method="GET")
            with urllib.request.urlopen(req,timeout=timeout) as resp:
                return True, f"GET {resp.status}"
        except urllib.error.HTTPError as e2:
            if e2.code < 500:
                return True, f"GET {e2.code} (up)"
            return False, f"GET {e2.code}"
        except Exception as e2:
            return False, f"{type(e).__name__}:{e}"

def command_ok(command):
    import shutil
    parts=command.strip().split()
    if not parts: return False,"empty"
    exe=Path(parts[0])
    if exe.is_file(): return True, f"exe ok:{exe.name}"
    if parts[0].lower() in {"python","python3","py"} and len(parts)>=2:
        script=Path(parts[1])
        if script.is_file(): return True, f"script ok:{script.name}"
        return False, f"script missing"
    which=shutil.which(parts[0])
    if which: return True, f"PATH:{Path(which).name}"
    return False, f"missing:{parts[0]}"

def find_all(n):
    out=[n]
    for c in n.get("children") or []:
        out.extend(find_all(c))
    return out

servers=json.load((Path.home()/".cursor"/"mcp.json").open(encoding="utf-8")).get("mcpServers") or {}
results={}
for name,cfg in sorted(servers.items()):
    if "url" in cfg:
        ok,detail=http_probe(cfg["url"])
    else:
        cmd=" ".join([cfg.get("command","")] + (cfg.get("args") or []))
        ok,detail=command_ok(cmd)
    results[name]={"ok":ok,"detail":detail}
    print(("OK" if ok else "FAIL"), name, detail)

# Docear MCP edits
mm=tool("get_mindmap_json",{"filePath":str(MAP),"includeFolded":True,"_audit":audit("读取导图清理删除按钮并打标")})
root=mm["root"]
nodes=find_all(root)
cancel=[n for n in nodes if "button_cancel" in (n.get("icons") or [])]
deleted=[]; cleared=[]
for n in cancel:
    kids=n.get("children") or []
    text=n.get("text") or ""
    nid=n["id"]
    if (not kids) and text.startswith("概览"):
        tool("remove_node",{"filePath":str(MAP),"nodeId":nid,"_audit":audit(f"删除误带删除按钮概览:{text[:30]}")})
        deleted.append(text[:80])
    else:
        tool("set_node_icon",{"filePath":str(MAP),"nodeId":nid,"iconName":"button_cancel","enabled":False,"_audit":audit(f"清除删除按钮图标:{text[:30]}")})
        cleared.append(text[:80])

mm=tool("get_mindmap_json",{"filePath":str(MAP),"includeFolded":True,"_audit":audit("重读连接器叶子")})
root=mm["root"]
conn=next(c for c in root["children"] if "连接" in (c.get("text") or ""))
leaves=[]
for g in conn.get("children") or []:
    for leaf in g.get("children") or []:
        leaves.append(leaf)

ICON_OK="yes"; ICON_BAD="closed"
marked=[]
for leaf in leaves:
    text=leaf.get("text") or ""
    name=text.split(" — ",1)[0].strip()
    info=results.get(name) or results.get(next((k for k in results if k.lower()==name.lower()), ""), {"ok":False,"detail":"missing"})
    ok=bool(info.get("ok"))
    icon=ICON_OK if ok else ICON_BAD
    for other in (ICON_OK, ICON_BAD, "button_cancel"):
        if other!=icon and other in (leaf.get("icons") or []):
            tool("set_node_icon",{"filePath":str(MAP),"nodeId":leaf["id"],"iconName":other,"enabled":False,"_audit":audit(f"清旧图标 {name}")})
    tool("set_node_icon",{"filePath":str(MAP),"nodeId":leaf["id"],"iconName":icon,"enabled":True,"_audit":audit(f"标记 {name} {'可用' if ok else '不可用'}")})
    marked.append({"name":name,"ok":ok,"detail":info.get("detail"),"icon":icon})
    print("MARK", name, icon, info.get("detail"))

OUT.write_text(json.dumps({"results":results,"deleted":deleted,"cleared":cleared,"marked":marked},ensure_ascii=False,indent=2),encoding="utf-8")
print("WROTE", OUT)
print("deleted", deleted)
print("cleared_count", len(cleared))
print("ok", sum(1 for m in marked if m["ok"]), "/", len(marked))
