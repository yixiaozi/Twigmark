#!/usr/bin/env bash
# Hermes no-agent mindmap backup — strategy B (GitHub primary), intent-first summaries
# Live on VPS: /root/.hermes/scripts/  — this folder is the versioned copy.
set -euo pipefail

export GIT_DIR=/data/mindmaps.git
export GIT_WORK_TREE=/data/mindmaps
export GIT_TERMINAL_PROMPT=0
SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
cd /data/mindmaps

git_quiet=(git -c core.quotepath=false -c advice.quotedCRLF=false -c advice.addIgnoredFile=false)
LOCK="${GIT_DIR}/backup.lock"

# Restore credentials if a failed GitHub 401 emptied the store.
if [[ ! -s /root/.git-credentials && -s /root/.git-credentials.bak ]]; then
  cp /root/.git-credentials.bak /root/.git-credentials
  chmod 600 /root/.git-credentials
fi

git_retry() {
  local n=0 rc=0
  local err
  err=$(mktemp)
  while true; do
    n=$((n + 1))
    rc=0
    "${git_quiet[@]}" "$@" >"$err" 2>&1 || rc=$?
    if [[ $rc -eq 0 ]]; then
      rm -f "$err"
      return 0
    fi
    if grep -qE 'index.lock|Unable to create|Another git process' "$err" && [[ $n -lt 5 ]]; then
      sleep $((n * 2))
      continue
    fi
    echo "git $* failed (exit $rc):" >&2
    cat "$err" >&2
    rm -f "$err"
    return "$rc"
  done
}

# Serialize against Docear Git sidebar (same git-dir; index.lock → exit 128).
exec 9>"$LOCK"
if ! flock -w 120 9; then
  echo "Could not acquire $LOCK within 120s (Docear or another backup still using git)" >&2
  exit 128
fi

ensure_on_master() {
  local branch
  branch=$("${git_quiet[@]}" symbolic-ref --short HEAD 2>/dev/null || echo "")
  if [[ "$branch" != "master" ]]; then
    echo "Backup uses master; switching from ${branch:-detached HEAD}" >&2
    git_retry checkout master
  fi
}

# Runtime / junk paths that must never block pull or enter commits.
path_is_noise() {
  local p="$1"
  case "$p" in
    .data|.data/*|*/.data|*/.data/*) return 0 ;;
    _data|_data/*|*/_data|*/_data/*) return 0 ;;
    .git/*|*/node_modules/*|.dropbox/*|*/.dropbox/*) return 0 ;;
    .khoj-index|.khoj-index/*|*/.khoj-index|*/.khoj-index/*) return 0 ;;
    *冲突副本*|*conflicted\ copy*|~*.mm|*.bkp|*.mm.bak) return 0 ;;
    *.db|*.db-shm|*.db-wal|*.lck) return 0 ;;
    *.log|.data/logs/*|*/logs/log.*) return 0 ;;
  esac
  return 1
}

path_is_ignored() {
  path_is_noise "$1"
}

# True when the only "change" is line endings (CRLF/LF), including phantom
# status-dirty cases where `git diff` is empty under autocrlf normalization.
path_is_line_ending_noise() {
  local p="$1"
  # Must be a tracked path; deletions/untracked are not EOL noise.
  if ! "${git_quiet[@]}" ls-files --error-unmatch -- "$p" >/dev/null 2>&1; then
    return 1
  fi
  # Visible content differs only by CR at EOL.
  if ! "${git_quiet[@]}" diff --quiet HEAD -- "$p" 2>/dev/null \
    && "${git_quiet[@]}" diff --ignore-cr-at-eol --quiet HEAD -- "$p" 2>/dev/null; then
    return 0
  fi
  # Phantom dirty: status says modified, but normalized diff is empty.
  if "${git_quiet[@]}" diff --quiet HEAD -- "$p" 2>/dev/null \
    && "${git_quiet[@]}" diff --quiet --cached -- "$p" 2>/dev/null; then
    return 0
  fi
  return 1
}

path_should_scrub() {
  path_is_noise "$1" || path_is_line_ending_noise "$1"
}

restore_paths() {
  local -a paths=("$@")
  [[ ${#paths[@]} -eq 0 ]] && return 0
  "${git_quiet[@]}" restore --staged --worktree --source=HEAD -- "${paths[@]}" 2>/dev/null || true
  "${git_quiet[@]}" checkout HEAD -- "${paths[@]}" 2>/dev/null || true
}

# Discard runtime junk + line-ending-only dirt so pull/commit are not blocked.
scrub_noise_worktree() {
  local -a dirty=()
  local p
  while IFS= read -r p; do
    [[ -z "$p" ]] && continue
    # Only scrub modified tracked files for EOL; noise paths also cover deletes.
    if path_is_noise "$p" || path_is_line_ending_noise "$p"; then
      dirty+=("$p")
    fi
  done < <("${git_quiet[@]}" status --porcelain -z | tr '\0' '\n' | sed -E 's/^.. //; s/^.* -> //')

  if [[ ${#dirty[@]} -eq 0 ]]; then
    return 0
  fi

  echo "scrub: restoring ${#dirty[@]} noise/EOL path(s) before pull" >&2
  restore_paths "${dirty[@]}"
}

# If pull still complains about overwrite, scrub only scrubbable blockers and retry once.
pull_ff_with_noise_scrub() {
  local err rc
  scrub_noise_worktree
  err=$(mktemp)
  rc=0
  "${git_quiet[@]}" pull -q --ff-only origin master >"$err" 2>&1 || rc=$?
  if [[ $rc -eq 0 ]]; then
    rm -f "$err"
    return 0
  fi

  if grep -q 'Your local changes to the following files would be overwritten by merge' "$err"; then
    local -a scrub_blockers=()
    local -a real_blockers=()
    local line in_list=0
    while IFS= read -r line; do
      if [[ "$line" == "Your local changes to the following files would be overwritten by merge:" ]]; then
        in_list=1
        continue
      fi
      if [[ $in_list -eq 1 ]]; then
        if [[ "$line" == Please* ]] || [[ -z "$line" ]]; then
          in_list=0
          continue
        fi
        # git prints paths indented with a tab
        line="${line#$'\t'}"
        line="${line## }"
        if path_should_scrub "$line"; then
          scrub_blockers+=("$line")
        else
          real_blockers+=("$line")
        fi
      fi
    done < "$err"

    if [[ ${#scrub_blockers[@]} -gt 0 && ${#real_blockers[@]} -eq 0 ]]; then
      echo "scrub: pull blocked by noise/EOL files; restoring and retrying once" >&2
      printf '%s\n' "${scrub_blockers[@]}" >&2
      restore_paths "${scrub_blockers[@]}"
      rc=0
      "${git_quiet[@]}" pull -q --ff-only origin master >"$err" 2>&1 || rc=$?
      if [[ $rc -eq 0 ]]; then
        rm -f "$err"
        return 0
      fi
    fi
  fi

  echo "git pull -q --ff-only origin master failed (exit $rc):" >&2
  cat "$err" >&2
  rm -f "$err"
  return "$rc"
}

ensure_on_master
git_retry fetch -q origin master
pull_ff_with_noise_scrub

path_has_real_change() {
  local p="$1"
  if path_is_ignored "$p" || path_is_line_ending_noise "$p"; then
    return 1
  fi
  if "${git_quiet[@]}" ls-files --error-unmatch -- "$p" >/dev/null 2>&1; then
    # Deleted tracked file counts as a real change.
    if [[ ! -e "$p" ]]; then
      return 0
    fi
    if "${git_quiet[@]}" diff --ignore-cr-at-eol --quiet HEAD -- "$p" \
      && "${git_quiet[@]}" diff --ignore-cr-at-eol --quiet --cached -- "$p"; then
      return 1
    fi
    return 0
  fi
  # Untracked (and not ignored by .gitignore / path_is_noise): include.
  return 0
}

# All non-ignored changes: tracked mods/deletes + untracked (respect .gitignore).
# NUL-delimited to avoid quoted-path / octal escape bugs.
mapfile -d '' -t raw_paths < <(
  {
    "${git_quiet[@]}" diff --ignore-cr-at-eol --name-only -z HEAD 2>/dev/null
    "${git_quiet[@]}" ls-files --others --exclude-standard -z 2>/dev/null
  } | sort -zu
)

paths=()
for p in "${raw_paths[@]}"; do
  [[ -z "$p" ]] && continue
  if path_has_real_change "$p"; then
    paths+=("$p")
  fi
done

if [[ ${#paths[@]} -eq 0 ]]; then
  echo "[SILENT]"
  exit 0
fi

# Stage in batches to avoid ARG_MAX on large trees.
batch=80
for ((i = 0; i < ${#paths[@]}; i += batch)); do
  git_retry add -- "${paths[@]:i:batch}"
done

if "${git_quiet[@]}" diff --cached --quiet; then
  echo "[SILENT]"
  exit 0
fi

# head/awk pipelines raise SIGPIPE (exit 141) under `set -o pipefail`.
set +o pipefail
summary_file=$(mktemp)
{
  echo "# 这一小时的活动线索（写概括，不要抄文件清单）"
  echo ""
  echo "- 时间: $(date '+%Y-%m-%d %H:%M %Z')"
  echo "- 变更文件数: ${#paths[@]}"
  echo ""

  # Intent clues still come mainly from mindmap diffs.
  python3 "$SCRIPT_DIR/mindmap_commit_context.py" "${paths[@]}" || true
  echo ""

  echo "## 变更路径类型（只作背景，不要罗列全部）"
  mm_n=0 md_n=0 other_n=0
  for p in "${paths[@]}"; do
    case "$p" in
      *.mm) mm_n=$((mm_n + 1)) ;;
      *.md) md_n=$((md_n + 1)) ;;
      *) other_n=$((other_n + 1)) ;;
    esac
  done
  echo "- .mm: ${mm_n}  .md: ${md_n}  其他: ${other_n}"
  echo ""
} >"$summary_file"
set -o pipefail

subject="思维导图备份 $(date +%Y-%m-%d_%H:%M)"
body=""

if [[ -f /root/.hermes/.env ]]; then
  set -a
  # shellcheck disable=SC1091
  source /root/.hermes/.env
  set +a
fi

ai_out=$(mktemp)
if python3 "$SCRIPT_DIR/mindmap_commit_ai.py" "$summary_file" >"$ai_out" 2>/dev/null; then
  if grep -q '^SUBJECT:' "$ai_out"; then
    subject=$(awk '/^SUBJECT:/{sub(/^SUBJECT:[[:space:]]*/, ""); print; exit}' "$ai_out" | cut -c1-72)
    body=$(awk 'found{print} /^BODY:/{found=1; next}' "$ai_out")
  else
    body=$(cat "$ai_out")
  fi
fi

if [[ -z "${body// }" ]]; then
  body="自动备份（模型摘要不可用），未展开文件清单。"
fi

rm -f "$ai_out" "$summary_file"

git_retry commit -m "$subject" -m "$body" \
  --author="Hermes Agent <hermes.agent@example.com>"

git_retry push origin master
echo "[SILENT]"
