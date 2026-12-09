#!/usr/bin/env bash
# Daily 06:30 Asia/Shanghai safe GitHub auto-sync for Campthink.
# Usage:
#   bash scripts/daily-github-sync.sh            # commit & push today's safe changes
#   bash scripts/daily-github-sync.sh --dry-run  # inspect what would be committed/pushed
set -euo pipefail

export TZ="Asia/Shanghai"
export PATH="/opt/homebrew/bin:/usr/local/bin:/usr/bin:/bin:/usr/sbin:/sbin:${PATH:-}"

REPO_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LOG_DIR="${REPO_DIR}/.local/runtime"
LOG_FILE="${LOG_DIR}/daily-github-sync.log"
LOCK_DIR="${LOG_DIR}/daily-github-sync.lock"
DRY_RUN=0

if [[ "${1:-}" == "--dry-run" ]]; then
  DRY_RUN=1
fi

mkdir -p "$LOG_DIR"

log() {
  local line
  line="[$(date '+%Y-%m-%d %H:%M:%S %Z')] $*"
  echo "$line"
  echo "$line" >> "$LOG_FILE"
}

# Prevent overlapping executions
if ! mkdir "$LOCK_DIR" 2>/dev/null; then
  log "SKIP: another daily-github-sync instance is already running."
  exit 0
fi
trap 'rmdir "$LOCK_DIR" 2>/dev/null || true' EXIT

# Auto-detect local Mihomo/bucd proxy (127.0.0.1:7897) when listening
if command -v nc >/dev/null 2>&1 && nc -z -w 1 127.0.0.1 7897 2>/dev/null; then
  export http_proxy="http://127.0.0.1:7897"
  export https_proxy="http://127.0.0.1:7897"
  export ALL_PROXY="socks5://127.0.0.1:7897"
  export NO_PROXY="localhost,127.0.0.1,::1"
fi

# Prefer gh credential helper when gh is authenticated
if command -v gh >/dev/null 2>&1 && gh auth status >/dev/null 2>&1; then
  gh auth setup-git >/dev/null 2>&1 || true
fi

cd "$REPO_DIR"

BRANCH="$(git rev-parse --abbrev-ref HEAD)"
if [[ "$BRANCH" != "main" ]]; then
  log "SKIP: current branch is '${BRANCH}', expected 'main'. Refusing automatic push."
  exit 0
fi

# Build candidate file list (respecting .gitignore)
STATUS_OUTPUT="$(git status --porcelain)"
AHEAD_COUNT="$(git rev-list --count origin/main..HEAD 2>/dev/null || echo 0)"

if [[ -z "$STATUS_OUTPUT" && "$AHEAD_COUNT" -eq 0 ]]; then
  log "NOOP: working tree is clean and main is up to date with origin/main."
  exit 0
fi

# Secret, sensitive-path, and oversized-file pre-flight guard
FORBIDDEN_PATH_RE='(^|/)(\.env($|\.[^e])|\.local/|output/|releases/|id_ed25519|campus_ai_deploy|.*\.pem$|.*\.key$|.*\.p12$|.*\.pfx$|.*\.sqlite3?$|.*\.sql\.gz$|.*\.jar$|.*\.war$|.*\.log$)'
SECRET_CONTENT_RE='-----BEGIN (RSA |EC |OPENSSH |DSA |PGP )?PRIVATE KEY-----|ghp_[A-Za-z0-9]{30,}|github_pat_[A-Za-z0-9_]{30,}|sk-[A-Za-z0-9]{24,}'

CANDIDATES=()
while IFS= read -r -d '' file; do
  CANDIDATES+=("$file")
done < <(git status --porcelain -z | python3 -c '
import sys
data = sys.stdin.buffer.read().split(b"\0")
i = 0
out = []
while i < len(data):
    entry = data[i]
    i += 1
    if not entry:
        continue
    status = entry[:2].decode("utf-8", "replace")
    path = entry[3:].decode("utf-8", "replace")
    if status[0] in ("R", "C") and i < len(data):
        i += 1
    if status.strip() != "D":
        out.append(path)
for p in out:
    sys.stdout.buffer.write(p.encode("utf-8") + b"\0")
')

VIOLATIONS=0
for file in "${CANDIDATES[@]:-}"; do
  [[ -z "$file" ]] && continue
  if [[ "$file" =~ $FORBIDDEN_PATH_RE ]]; then
    log "BLOCKED forbidden path: $file"
    VIOLATIONS=$((VIOLATIONS + 1))
    continue
  fi
  if [[ -f "$file" ]]; then
    SIZE="$(stat -f%z "$file" 2>/dev/null || echo 0)"
    if (( SIZE > 5242880 )); then
      log "BLOCKED file larger than 5MB (${SIZE} bytes): $file"
      VIOLATIONS=$((VIOLATIONS + 1))
      continue
    fi
    if LC_ALL=C grep -Iq . "$file" 2>/dev/null; then
      if grep -Eq "$SECRET_CONTENT_RE" "$file" 2>/dev/null; then
        # Ignore self-reference inside this guard script
        if [[ "$file" != "scripts/daily-github-sync.sh" ]]; then
          log "BLOCKED potential secret pattern in: $file"
          VIOLATIONS=$((VIOLATIONS + 1))
        fi
      fi
    fi
  fi
done

if (( VIOLATIONS > 0 )); then
  log "ABORT: ${VIOLATIONS} safety check violation(s) found. No commit or push performed."
  exit 2
fi

TODAY="$(date '+%Y-%m-%d')"
CHANGED_COUNT="$(printf '%s\n' "$STATUS_OUTPUT" | grep -c . || true)"

# Summarize touched areas for a clean Conventional Commit message
AREAS=()
if grep -q 'campus-ai-server/' <<< "$STATUS_OUTPUT"; then AREAS+=("server"); fi
if grep -q 'campus-ai-web/' <<< "$STATUS_OUTPUT"; then AREAS+=("web"); fi
if grep -q 'deploy/' <<< "$STATUS_OUTPUT"; then AREAS+=("deploy"); fi
if grep -qE '(docs/|README\.md|\.github/)' <<< "$STATUS_OUTPUT"; then AREAS+=("docs"); fi
if grep -q 'scripts/' <<< "$STATUS_OUTPUT"; then AREAS+=("automation"); fi
if (( ${#AREAS[@]} == 0 )); then AREAS+=("workspace"); fi
AREA_LABEL="$(IFS=,; echo "${AREAS[*]}")"

COMMIT_MSG="chore(sync): daily update ${TODAY} (${AREA_LABEL}, ${CHANGED_COUNT} files)"

if (( DRY_RUN == 1 )); then
  log "DRY-RUN OK: ${CHANGED_COUNT} working-tree change(s), ${AHEAD_COUNT} unpushed commit(s). Safety checks passed."
  log "DRY-RUN commit message: ${COMMIT_MSG}"
  exit 0
fi

# Verify non-interactive push credentials before committing so we don't leave failed state silently
if ! GIT_TERMINAL_PROMPT=0 git ls-remote --exit-code origin HEAD >/dev/null 2>&1; then
  log "ERROR: cannot reach origin or GitHub authentication is missing. Run 'gh auth login -w' once."
  exit 3
fi

if [[ -n "$STATUS_OUTPUT" ]]; then
  git add -A
  if ! git diff --cached --quiet; then
    git commit -m "$COMMIT_MSG"
    log "COMMITTED: $(git rev-parse --short HEAD) - ${COMMIT_MSG}"
  fi
fi

# Rebase cleanly if remote moved ahead, then push (never force-push)
GIT_TERMINAL_PROMPT=0 git pull --rebase --autostash origin main
GIT_TERMINAL_PROMPT=0 git push origin main
log "PUSHED: $(git rev-parse --short HEAD) -> origin/main"
