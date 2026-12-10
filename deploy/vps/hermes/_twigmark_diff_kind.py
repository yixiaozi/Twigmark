#!/usr/bin/env python3
import os
import subprocess

GIT = ["git", "--git-dir=/data/mindmaps.git", "--work-tree=/data/mindmaps"]
os.chdir("/data/mindmaps")

out = subprocess.check_output(
    GIT + ["status", "--porcelain", "--", ".Twigmark"],
    text=True,
    errors="replace",
)
paths = []
for line in out.splitlines():
    p = line[3:]
    if len(p) >= 2 and p[0] == '"' and p[-1] == '"':
        p = p[1:-1]
    if "M" in line[:2]:
        paths.append(p)

print("modified", len(paths))
crlf = real = 0
real_samples = []
for p in paths:
    r_cr = subprocess.run(
        GIT + ["diff", "--ignore-cr-at-eol", "--quiet", "HEAD", "--", p],
        stdout=subprocess.DEVNULL,
        stderr=subprocess.DEVNULL,
    )
    r_all = subprocess.run(
        GIT + ["diff", "--quiet", "HEAD", "--", p],
        stdout=subprocess.DEVNULL,
        stderr=subprocess.DEVNULL,
    )
    if r_all.returncode == 0:
        continue
    if r_cr.returncode == 0:
        crlf += 1
    else:
        real += 1
        if len(real_samples) < 10:
            ns = subprocess.check_output(
                GIT + ["diff", "--numstat", "HEAD", "--", p],
                text=True,
                errors="replace",
            ).strip()
            real_samples.append((p, ns))

print("crlf_only", crlf)
print("content_diff", real)
for p, ns in real_samples:
    print("REAL", ns, p)

for name in [".Twigmark/working-directory.txt", ".Twigmark/config-directory.txt"]:
    print("---", name, "---")
    print("WORKTREE:", open(name, encoding="utf-8", errors="replace").read().strip())
    print(
        "HEAD:",
        subprocess.check_output(
            GIT + ["show", f"HEAD:{name}"], text=True, errors="replace"
        ).strip(),
    )
