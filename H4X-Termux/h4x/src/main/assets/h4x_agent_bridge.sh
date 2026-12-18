#!/data/data/com.termux/files/usr/bin/bash
# H4X Termux Agent Bridge Helper
set -euo pipefail

ACTION="${1:-help}"
shift || true

case "$ACTION" in
  list)
    TARGET="${1:-$HOME}"
    ls -la --group-directories-first "$TARGET" | head -n 80
    ;;
  read)
    FILE="${1:?file required}"
    if [ ! -f "$FILE" ]; then
      echo "File not found: $FILE" >&2
      exit 1
    fi
    nl -ba "$FILE" | head -n 250
    ;;
  write-b64)
    FILE="${1:?file required}"
    B64="${2:?base64 required}"
    mkdir -p "$(dirname "$FILE")"
    printf '%s' "$B64" | base64 -d > "$FILE"
    echo "Wrote $(wc -c < "$FILE") bytes to $FILE"
    ;;
  check-clis)
    for bin in node npm git python3 gemini codex claude opencode gh; do
      if command -v "$bin" >/dev/null 2>&1; then
        echo "OK $bin -> $(command -v "$bin")"
      else
        echo "MISSING $bin"
      fi
    done
    ;;
  git-push)
    DIR="${1:-$HOME/projects}"
    MSG="${2:-Update via H4X Agent}"
    BRANCH="${3:-main}"
    cd "$DIR"
    git add -A
    if git diff --cached --quiet; then
      echo "No local changes to commit; pushing $BRANCH..."
    else
      git commit -m "$MSG"
    fi
    git push origin "$BRANCH"
    ;;
  *)
    echo "Usage: h4x_agent_bridge.sh {list|read|write-b64|check-clis|git-push}"
    ;;
esac
