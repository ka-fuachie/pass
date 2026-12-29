#!/usr/bin/env bash
# What is different since the last release, from the commits that a user would notice.
set -euo pipefail
last=$(git describe --tags --abbrev=0 2>/dev/null || true)
[ -n "$last" ] || { echo "The first version."; exit 0; }
git log --reverse --format=%s "$last..HEAD" | grep -E '^(✨|🐛|💄|⚡️|🔒|🔐|🚸|🍱)' | sed -E 's/^[^ ]+ \(([a-z, ]+)\) /- \1: /' || echo "Small things."
