#!/usr/bin/env python3
import os
import subprocess

GIT = ["git", "--git-dir=/data/mindmaps.git", "--work-tree=/data/mindmaps"]
os.chdir("/data/mindmaps")

samples = [
    "02自我发展/01学会赚钱/地摊/.doc/城市地摊财富秘籍.pdf",
    "02自我发展/04个人改造/健康/.docs/保险/好医保·长期医疗-电子保单.pdf",
    "02自我发展/02精彩生活/01徒步露营/.files/徒步.xlsx",
    ".AI/Tools/hermes-backup/mindmap-git-backup.sh",
]


def in_head(path: str) -> bool:
    return (
        subprocess.run(
            GIT + ["cat-file", "-e", f"HEAD:{path}"],
            capture_output=True,
        ).returncode
        == 0
    )


out = subprocess.check_output(GIT + ["status", "--porcelain"], text=True, errors="replace")
deleted = []
for line in out.splitlines():
    if "D" not in line[:2]:
        continue
    path = line[3:]
    if len(path) >= 2 and path[0] == '"' and path[-1] == '"':
        path = path[1:-1]
        # git may octal-escape UTF-8 inside quotes; leave as-is if already unicode
    deleted.append(path)

print("deleted_status_count", len(deleted))
missing_on_disk = sum(1 for p in deleted if not os.path.exists(p))
still_in_head = sum(1 for p in deleted if in_head(p))
print("among_them_missing_on_disk", missing_on_disk)
print("among_them_still_in_HEAD", still_in_head)
print("SAMPLES")
for p in samples:
    print(p)
    print("  in_HEAD_commit:", in_head(p))
    print("  on_server_disk:", os.path.exists(p))
