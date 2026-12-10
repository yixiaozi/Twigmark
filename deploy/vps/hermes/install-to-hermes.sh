#!/usr/bin/env bash
# Point /root/.hermes/scripts mindmap backup entrypoints at the mindmap-library copy.
# Source of truth: <mindmaps>/.AI/Tools/hermes-backup/
set -euo pipefail

LIB_DEFAULT="/data/mindmaps/.AI/Tools/hermes-backup"
LIVE_DEFAULT="/root/.hermes/scripts"

LIB="${HERMES_BACKUP_LIB:-$LIB_DEFAULT}"
LIVE="${HERMES_SCRIPTS_DIR:-$LIVE_DEFAULT}"

if [[ ! -d "$LIB" ]]; then
  echo "ERROR: library dir missing: $LIB" >&2
  exit 1
fi

mkdir -p "$LIVE"

files=(
  mindmap-git-backup.sh
  mindmap_commit_ai.py
  mindmap_commit_context.py
)

for f in "${files[@]}"; do
  src="$LIB/$f"
  dst="$LIVE/$f"
  if [[ ! -f "$src" ]]; then
    echo "ERROR: missing $src" >&2
    exit 1
  fi
  # Backup any previous real file once (not if already our symlink).
  if [[ -e "$dst" && ! -L "$dst" ]]; then
    bak="$dst.bak-before-symlink-$(date +%Y%m%d%H%M%S)"
    mv -f "$dst" "$bak"
    echo "backed up $dst -> $bak"
  fi
  ln -sfn "$src" "$dst"
  echo "link $dst -> $src"
done

chmod +x "$LIB/mindmap-git-backup.sh" "$LIB/mindmap_commit_ai.py" "$LIB/mindmap_commit_context.py" || true
bash -n "$LIVE/mindmap-git-backup.sh"
echo "OK: Hermes scripts now follow $LIB"
