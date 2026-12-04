#!/usr/bin/env bash
# Sync AI reviewer instructions to bot-specific mirror paths.
# AGENTS.md is the canonical source.
#
# Usage (run from repo root):
#   bash scripts/sync-agent-instructions.sh                # source = working-tree AGENTS.md
#   bash scripts/sync-agent-instructions.sh path/to/source # source = explicit path (e.g., a
#                                                          # tempfile from `git show :AGENTS.md`,
#                                                          # used by the pre-commit hook)
set -euo pipefail

REPO_ROOT="$(git rev-parse --show-toplevel)"
cd "$REPO_ROOT"

source_path="${1:-AGENTS.md}"
MIRRORS=(".github/copilot-instructions.md" ".gemini/styleguide.md")

if [ ! -f "$source_path" ]; then
  echo "ERROR: source $source_path not found" >&2
  exit 1
fi

changed=0
for mirror in "${MIRRORS[@]}"; do
  mkdir -p "$(dirname "$mirror")"
  if [ ! -f "$mirror" ] || ! cmp -s "$source_path" "$mirror"; then
    cp "$source_path" "$mirror"
    echo "Synced: $source_path -> $mirror"
    changed=1
  fi
done

[ $changed -eq 0 ] && echo "Mirrors already in sync"
exit 0
