#!/usr/bin/env bash
# check/throwaway-key.sh <folder>: a key like the one release/key.sh makes, to try the signing with. It signs nothing real.
set -eu
umask 077
mkdir -p "$1"
openssl rand -hex 24 > "$1/password.txt"
openssl req -x509 -newkey rsa:2048 -sha256 -nodes -days 30 -subj "/CN=Pass" -keyout "$1/key.pem" -out "$1/cert.pem" 2>/dev/null
openssl pkcs12 -export -name pass -inkey "$1/key.pem" -in "$1/cert.pem" -out "$1/pass.p12" -passout "file:$1/password.txt"
