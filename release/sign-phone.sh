#!/usr/bin/env bash
# release/sign-phone.sh <in.apk> <out.apk>: signs with the owner's key, from SIGNING_KEY and SIGNING_PASSWORD.
set -euo pipefail
: "${SIGNING_KEY:?is not set}" "${SIGNING_PASSWORD:?is not set}"
export SIGNING_PASSWORD
WORK=$(mktemp -d); trap 'rm -rf "$WORK"' EXIT
umask 077
echo "$SIGNING_KEY" | base64 -d > "$WORK/key.p12"
TOOLS=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
"$TOOLS/zipalign" -p -f 4 "$1" "$WORK/aligned.apk"
"$TOOLS/apksigner" sign --ks "$WORK/key.p12" --ks-type PKCS12 --ks-key-alias pass --ks-pass env:SIGNING_PASSWORD --out "$2" "$WORK/aligned.apk"
"$TOOLS/apksigner" verify "$2"
