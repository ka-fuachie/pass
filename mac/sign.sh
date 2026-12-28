#!/bin/bash
# Signs mac/out/Pass.app. With SIGNING_KEY (a .p12 file in base64) and SIGNING_PASSWORD it uses the owner's key, and without
# them no key at all. macOS remembers what Pass may do by who signed it, so every release needs the same certificate. The one
# in the .p12 does not say that it is for code, and macOS wants that. So one that does is made here from the same key, with
# nothing left to chance, so it comes out the same every time.
set -euo pipefail
cd "$(dirname "$0")"
APP=out/Pass.app SHARE=out/Pass.app/Contents/PlugIns/PassShare.appex ID=dev.fuachie.pass
if [ -z "${SIGNING_KEY:-}" ]; then
    codesign --force --sign - --entitlements Share/Share.entitlements "$SHARE"
    codesign --force --sign - "$APP"
    exit 0
fi
export SIGNING_PASSWORD
WORK=$(mktemp -d) CHAIN=pass-$$.keychain
trap 'security delete-keychain $CHAIN 2>/dev/null || true; rm -rf "$WORK"' EXIT
umask 077
openssl() { /usr/bin/openssl "$@"; }
# macOS only takes what its own openssl wrote, but the key can come from a newer one.
echo "$SIGNING_KEY" | base64 -d > "$WORK/key.p12"
for tool in /usr/bin/openssl /opt/homebrew/opt/openssl@3/bin/openssl; do
    [ -x "$tool" ] && "$tool" pkcs12 -in "$WORK/key.p12" -passin env:SIGNING_PASSWORD -nocerts -nodes -out "$WORK/key.pem" 2>/dev/null && [ -s "$WORK/key.pem" ] && break
done
[ -s "$WORK/key.pem" ] || { echo "Could not open the signing key"; exit 1; }

mkdir "$WORK/ca"; touch "$WORK/ca/index.txt"; echo 01 > "$WORK/ca/serial"
cat > "$WORK/ca.cnf" <<C
[ca]
default_ca = pass
[pass]
database = $WORK/ca/index.txt
serial = $WORK/ca/serial
new_certs_dir = $WORK/ca
default_md = sha256
policy = any
x509_extensions = code
[any]
commonName = supplied
[req]
distinguished_name = name
prompt = no
[name]
CN = Pass
[code]
basicConstraints = critical,CA:FALSE
keyUsage = critical,digitalSignature
extendedKeyUsage = critical,codeSigning
C
openssl req -new -key "$WORK/key.pem" -config "$WORK/ca.cnf" -out "$WORK/ask.pem"
openssl ca -batch -notext -selfsign -config "$WORK/ca.cnf" -keyfile "$WORK/key.pem" -in "$WORK/ask.pem" -out "$WORK/cert.pem" -startdate 20260101000000Z -enddate 20760101000000Z 2>/dev/null
CERT=$(openssl x509 -in "$WORK/cert.pem" -outform der | shasum | cut -d' ' -f1 | tr a-f A-F)
openssl pkcs12 -export -name Pass -inkey "$WORK/key.pem" -in "$WORK/cert.pem" -out "$WORK/code.p12" -passout pass:here
rm "$WORK/key.pem"

security create-keychain -p here $CHAIN
security set-keychain-settings $CHAIN
security unlock-keychain -p here $CHAIN
security import "$WORK/code.p12" -k $CHAIN -P here -f pkcs12 -T /usr/bin/codesign >/dev/null
security set-key-partition-list -S apple-tool:,apple:,codesign: -s -k here $CHAIN >/dev/null
BEFORE=$(security list-keychains -d user | tr -d '"')
security list-keychains -d user -s $CHAIN $BEFORE
for one in "$ID.share:$SHARE" "$ID:$APP"; do
    id=${one%%:*} path=${one#*:}
    rule="identifier \"$id\" and certificate leaf = H\"$CERT\""
    codesign --force --timestamp=none --sign "$CERT" --identifier "$id" $([ "$id" = $ID ] || echo --entitlements Share/Share.entitlements) -r="designated => $rule" "$path"
    codesign --verify --strict -R="$rule" "$path"
done
security list-keychains -d user -s $BEFORE
codesign -d -r- "$APP" 2>&1 | grep designated
