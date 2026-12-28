#!/usr/bin/env bash
# Makes the key that signs releases and gives it to GitHub. Run it once, on your own computer. It needs gh, signed in.
# Keep a copy of the folder it makes. Without the key, no update installs over the app.
set -eu
umask 077
REPO=ka-fuachie/pass
KEEP=${KEEP:-$HOME/pass-key}

command -v gh >/dev/null && gh auth status >/dev/null 2>&1 || { echo "Install gh (brew install gh) and sign in with: gh auth login"; exit 1; }
if [ -e "$KEEP/pass.p12" ]; then
  echo "Using the key that is already in $KEEP"
else
  mkdir -p "$KEEP"
  WORK=$(mktemp -d); trap 'rm -rf "$WORK"' EXIT
  openssl rand -hex 24 > "$WORK/password.txt"
  openssl req -x509 -newkey rsa:4096 -sha256 -nodes -days 18250 -subj "/CN=Pass" -keyout "$WORK/key.pem" -out "$WORK/cert.pem" 2>/dev/null
  openssl pkcs12 -export -name pass -inkey "$WORK/key.pem" -in "$WORK/cert.pem" -out "$WORK/pass.p12" -passout "file:$WORK/password.txt"
  mv "$WORK/pass.p12" "$WORK/password.txt" "$KEEP/"
  echo "Made a key in $KEEP"
fi
openssl base64 -A -in "$KEEP/pass.p12" | gh secret set SIGNING_KEY -R "$REPO"
tr -d '\n' < "$KEEP/password.txt" | gh secret set SIGNING_PASSWORD -R "$REPO"
gh workflow run release.yml -R "$REPO"
echo "GitHub has the key now and is making the release. It takes a while: https://github.com/$REPO/actions/workflows/release.yml"
echo "Copy $KEEP somewhere safe, like a password manager. GitHub never shows it again."
