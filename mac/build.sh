#!/bin/sh
# Builds Pass.app into mac/out. Needs Xcode or its command line tools.
#   mac/build.sh           a test build, with the blueprint icon
#   mac/build.sh release   the real one
set -e
cd "$(dirname "$0")"
version=$(cat ../version.txt)
app=out/Pass.app/Contents
rm -rf out/Pass.app && mkdir -p "$app/MacOS" "$app/Resources"
swiftc -O -swift-version 5 -target arm64-apple-macos15.0 Link/*.swift App/*.swift UI/*.swift -o "$app/MacOS/Pass"
cp Info.plist "$app/"
if [ "$1" = release ]; then icon=release; else icon=test; fi
cp icon/$icon.icns "$app/Resources/icon.icns"
plutil -replace CFBundleShortVersionString -string "$version" "$app/Info.plist"
plutil -replace CFBundleVersion -string "$version" "$app/Info.plist"
codesign --force --sign - out/Pass.app
