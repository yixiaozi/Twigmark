#!/usr/bin/env python3
import os
import subprocess
import sys

GIT = ["git", "--git-dir=/data/mindmaps.git", "--work-tree=/data/mindmaps"]
os.chdir("/data/mindmaps")

out = subprocess.check_output(GIT + ["status", "--porcelain"], text=True, errors="replace")
deleted = []
for line in out.splitlines():
    if "D" not in line[:2]:
        continue
    path = line[3:]
    if len(path) >= 2 and path[0] == '"' and path[-1] == '"':
        path = path[1:-1]
    deleted.append(path)

print("to_restore", len(deleted))
if not deleted:
    print("nothing")
    sys.exit(0)

# batch to avoid arg max
batch = 50
restored = 0
for i in range(0, len(deleted), batch):
    chunk = deleted[i : i + batch]
    r = subprocess.run(
        GIT + ["checkout", "HEAD", "--"] + chunk,
        capture_output=True,
        text=True,
        errors="replace",
    )
    if r.returncode != 0:
        print("FAIL batch", i, r.stderr[:500])
        # try one by one
        for p in chunk:
            r2 = subprocess.run(
                GIT + ["checkout", "HEAD", "--", p],
                capture_output=True,
                text=True,
                errors="replace",
            )
            if r2.returncode == 0 and os.path.exists(p):
                restored += 1
            else:
                print("FAIL", p, r2.stderr[:200])
    else:
        restored += sum(1 for p in chunk if os.path.exists(p))
    print(f"progress {min(i+batch, len(deleted))}/{len(deleted)}")

missing = [p for p in deleted if not os.path.exists(p)]
print("restored_ok", len(deleted) - len(missing))
print("still_missing", len(missing))
for p in missing[:20]:
    print(" missing", p)

# remaining deleted status
out2 = subprocess.check_output(GIT + ["status", "--porcelain"], text=True, errors="replace")
still_d = sum(1 for line in out2.splitlines() if "D" in line[:2])
print("status_deleted_remaining", still_d)
