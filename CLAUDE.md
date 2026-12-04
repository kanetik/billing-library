@AGENTS.md

# billing-library — Claude instructions

This repo's PC needs are in `docs/_internal/pc-setup.md`.

## AI Reviewer Instructions

Cross-bot PR review guidance lives in `AGENTS.md` (canonical). It's auto-mirrored to `.github/copilot-instructions.md` (Copilot) and `.gemini/styleguide.md` (Gemini) by `.githooks/pre-commit`, which runs `scripts/sync-agent-instructions.sh`. **Edit `AGENTS.md` only** — mirror edits get overwritten on the next commit.

Enable the hooks in a fresh clone: `git config core.hooksPath .githooks`.
