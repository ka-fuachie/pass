#!/bin/sh
# Runs the phone's connection code against the Mac's. Needs a Mac with Java.
set -e
cd "$(dirname "$0")/../.."
out=${TMPDIR:-/tmp}/pass-both
mkdir -p "$out"
swiftc -O -swift-version 5 -target arm64-apple-macos15.0 mac/Link/*.swift check/both/tool/main.swift -o "$out/tool"
"$out/tool" "$(mktemp -d)" keys
phone/gradlew -q -p phone :link:both --args="$out/tool"
