#!/usr/bin/env bash
set -euo pipefail

cp /tmp/install-to-hermes.sh /data/mindmaps/.AI/Tools/hermes-backup/install-to-hermes.sh
chmod +x /data/mindmaps/.AI/Tools/hermes-backup/install-to-hermes.sh /tmp/install-to-hermes.sh
bash /tmp/install-to-hermes.sh

echo "==== links ===="
ls -la /root/.hermes/scripts/mindmap-git-backup.sh /root/.hermes/scripts/mindmap_commit_ai.py /root/.hermes/scripts/mindmap_commit_context.py

cat > /data/mindmaps/.AI/Tools/hermes-backup/README.md << 'EOF'
# Hermes 导图自动备份脚本

## 单一真源

本目录是脚本的 Git 真源。服务器上 Hermes 通过符号链接执行这里的文件：

- 真源：`/data/mindmaps/.AI/Tools/hermes-backup/`
- 入口：`/root/.hermes/scripts/mindmap-*.{sh,py}` → 指向本目录

改脚本：只改本目录 → commit/push；线上立刻跟着变（同机符号链接）。

## 安装 / 重装链接

```bash
bash /data/mindmaps/.AI/Tools/hermes-backup/install-to-hermes.sh
```

## 定时任务

Hermes job：`Hermes Mindmap Hourly Backup`（当前约每 15 分钟），`script: mindmap-git-backup.sh`。

## 行为

1. 先 `pull --ff-only`
2. 自动还原运行时噪音 + 仅换行差异
3. 除 `.gitignore` / 噪音外，有改动就 `add` + `commit` + `push`
EOF

export GIT_DIR=/data/mindmaps.git
export GIT_WORK_TREE=/data/mindmaps
export GIT_TERMINAL_PROMPT=0
cd /data/mindmaps

flock -w 180 /data/mindmaps.git/backup.lock bash -c '
set -euo pipefail
export GIT_DIR=/data/mindmaps.git GIT_WORK_TREE=/data/mindmaps
cd /data/mindmaps
git add -- .AI/Tools/hermes-backup/install-to-hermes.sh .AI/Tools/hermes-backup/README.md
if git diff --cached --quiet; then
  echo "no commit needed"
else
  git commit -m "hermes-backup: 用符号链接对齐线上脚本" -m "新增 install-to-hermes.sh，让 /root/.hermes/scripts 指向导图库真源。" --author="Hermes Agent <hermes.agent@example.com>"
  git push origin master
fi
git log -1 --oneline -- .AI/Tools/hermes-backup/
'
