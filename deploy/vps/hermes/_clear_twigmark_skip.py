#!/usr/bin/env python3
"""Undo mistaken skip-worktree on .Twigmark; scrub EOL-only dirt via checkout."""
import os
import subprocess

GIT = ["git", "--git-dir=/data/mindmaps.git", "--work-tree=/data/mindmaps"]
os.chdir("/data/mindmaps")


def run(args):
    return subprocess.run(args, capture_output=True, text=True, errors="replace")


files = subprocess.check_output(
    GIT + ["ls-files", "--", ".Twigmark"], text=True, errors="replace"
).splitlines()
print("twigmark_tracked", len(files))
for i in range(0, len(files), 80):
    run(GIT + ["update-index", "--no-skip-worktree", "--"] + files[i : i + 80])
skip = subprocess.check_output(
    GIT + ["ls-files", "-v", "--", ".Twigmark"], text=True, errors="replace"
)
print("skip_bits_after_clear", sum(1 for l in skip.splitlines() if l.startswith("S")))

# Restore EOL/phantom dirty tracked files (any path)
out = run(GIT + ["status", "--porcelain"]).stdout
eol = []
for line in out.splitlines():
    if "M" not in line[:2]:
        continue
    path = line[3:]
    if len(path) >= 2 and path[0] == '"' and path[-1] == '"':
        path = path[1:-1]
    r_all = run(GIT + ["diff", "--quiet", "HEAD", "--", path]).returncode
    r_cr = run(GIT + ["diff", "--ignore-cr-at-eol", "--quiet", "HEAD", "--", path]).returncode
    r_cached = run(GIT + ["diff", "--quiet", "--cached", "--", path]).returncode
    if (r_all != 0 and r_cr == 0) or (r_all == 0 and r_cached == 0):
        eol.append(path)

print("eol_or_phantom_to_restore", len(eol))
for i in range(0, len(eol), 50):
    chunk = eol[i : i + 50]
    run(GIT + ["checkout", "HEAD", "--"] + chunk)

print(
    "twigmark_dirty_after",
    len([l for l in run(GIT + ["status", "--porcelain", "--", ".Twigmark"]).stdout.splitlines() if l]),
)
print(
    "total_dirty_after",
    len([l for l in run(GIT + ["status", "--porcelain"]).stdout.splitlines() if l]),
)
