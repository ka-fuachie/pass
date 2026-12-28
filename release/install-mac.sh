#!/bin/bash
# Installs the newest Pass on a Mac, or updates it. Pass is not signed by Apple, which costs money, so macOS would not open
# a copy downloaded with a browser. This one it does.
set -euo pipefail
work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
echo "Getting Pass"
curl -fsSL https://github.com/ka-fuachie/pass/releases/latest/download/pass-mac.zip -o "$work/pass.zip"
ditto -x -k "$work/pass.zip" "$work"
codesign --verify --strict "$work/Pass.app"
pkill -x Pass 2>/dev/null && sleep 1 || true
rm -rf /Applications/Pass.app
mv "$work/Pass.app" /Applications/
open /Applications/Pass.app
echo "Pass is in the menu bar"
