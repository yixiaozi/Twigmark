#!/usr/bin/env python3
import os
import subprocess

GIT = ["git", "--git-dir=/data/mindmaps.git", "--work-tree=/data/mindmaps"]
os.chdir("/data/mindmaps")


def run(args):
    return subprocess.run(args, capture_output=True, text=True, errors="replace")


out = run(GIT + ["status", "--porcelain", "--", "09记录存档/01AI对话/01Cursor/daily"]).stdout
print("status_lines:")
print(out or "(clean)")

paths = []
for line in out.splitlines():
    path = line[3:]
    if len(path) >= 2 and path[0] == '"' and path[-1] == '"':
        path = path[1:-1]
    if path.endswith(".mm"):
        paths.append((line[:2], path))

print("mm_count", len(paths))
for code, path in paths:
    r_all = run(GIT + ["diff", "--quiet", "HEAD", "--", path]).returncode
    r_cr = run(
        GIT + ["diff", "--ignore-cr-at-eol", "--quiet", "HEAD", "--", path]
    ).returncode
    r_cached = run(GIT + ["diff", "--quiet", "--cached", "--", path]).returncode
    ns = run(GIT + ["diff", "--numstat", "HEAD", "--", path]).stdout.strip()
    kind = (
        "crlf_only"
        if (r_all != 0 and r_cr == 0)
        else (
            "phantom_or_clean_diff"
            if (r_all == 0 and r_cached == 0)
            else "real_content"
        )
    )
    print(f"{code} {kind} numstat={ns!r} {path}")
