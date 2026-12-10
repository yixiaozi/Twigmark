#!/usr/bin/env python3
import subprocess
from collections import Counter

out = subprocess.check_output(
    [
        "git",
        "--git-dir=/data/mindmaps.git",
        "--work-tree=/data/mindmaps",
        "status",
        "--porcelain",
    ],
    text=True,
    errors="replace",
)
rows = []
for line in out.splitlines():
    if not line:
        continue
    code = line[:2]
    path = line[3:]
    if len(path) >= 2 and path[0] == '"' and path[-1] == '"':
        path = path[1:-1]
    top = path.split("/", 1)[0]
    kind = "deleted" if "D" in code else ("untracked" if "?" in code else "modified")
    rows.append((code, kind, top, path))

print("TOTAL", len(rows))
print("BY_KIND")
for k, v in Counter(kind for _, kind, _, _ in rows).most_common():
    print(f"  {k}: {v}")
print("BY_TOP")
for k, v in Counter(top for _, _, top, _ in rows).most_common():
    print(f"  {k}: {v}")
print("NON_TWIGMARK")
for code, kind, top, path in rows:
    if top == ".Twigmark":
        continue
    print(f"  {code} {path}")
print("TWIGMARK_COUNT", sum(1 for _, _, top, _ in rows if top == ".Twigmark"))
