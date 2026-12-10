#!/usr/bin/env bash
set -euo pipefail
export GIT_DIR=/data/mindmaps.git
export GIT_WORK_TREE=/data/mindmaps
export GIT_TERMINAL_PROMPT=0
cd /data/mindmaps
git add -- .AI/Tools/hermes-backup/
if git diff --cached --quiet; then
  echo "nothing staged"
  git status --porcelain -- .AI/Tools/hermes-backup/ || true
  exit 0
fi
git commit -m "更新 Hermes 导图自动备份脚本" -m "与 /root/.hermes/scripts 对齐：全量非忽略文件提交、换行噪音自动忽略、DeepSeek 摘要模型。" --author="Hermes Agent <hermes.agent@example.com>"
git push origin master
git log -1 --stat -- .AI/Tools/hermes-backup/
