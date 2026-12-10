#!/usr/bin/env python3
import os
import subprocess

GIT = ["git", "--git-dir=/data/mindmaps.git", "--work-tree=/data/mindmaps"]
os.chdir("/data/mindmaps")


def run(args):
    return subprocess.run(args, capture_output=True, text=True, errors="replace")


before = run(GIT + ["status", "--porcelain", "--", ".Twigmark"]).stdout
print("before_twigmark", len([l for l in before.splitlines() if l]))

files = (
    subprocess.check_output(GIT + ["ls-files", "--", ".Twigmark"], text=True, errors="replace")
    .splitlines()
)
print("twigmark_tracked", len(files))

for i in range(0, len(files), 80):
    chunk = files[i : i + 80]
    run(GIT + ["update-index", "--no-skip-worktree", "--"] + chunk)
run(GIT + ["checkout", "HEAD", "--", ".Twigmark"])
for i in range(0, len(files), 80):
    chunk = files[i : i + 80]
    run(GIT + ["update-index", "--skip-worktree", "--"] + chunk)

after = run(GIT + ["status", "--porcelain", "--", ".Twigmark"]).stdout
print("after_twigmark", len([l for l in after.splitlines() if l]))
skip = subprocess.check_output(GIT + ["ls-files", "-v", "--", ".Twigmark"], text=True, errors="replace")
print("skip_bits", sum(1 for l in skip.splitlines() if l.startswith("S")))
total = run(GIT + ["status", "--porcelain"]).stdout
print("remaining_total", len([l for l in total.splitlines() if l]))
