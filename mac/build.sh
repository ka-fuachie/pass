#!/bin/sh
# Builds Pass.app into mac/out. Needs Xcode or its command line tools.
#   mac/build.sh           a test build, with the blueprint icon
#   mac/build.sh release   the real one
set -e
cd "$(dirname "$0")"
version=$(cat ../version.txt)
if [ "$1" = release ]; then icon=release; else icon=test; fi
app=out/Pass.app/Contents
share=$app/PlugIns/PassShare.appex/Contents
rm -rf out/Pass.app && mkdir -p "$app/MacOS" "$app/Resources" "$share/MacOS" "$share/Resources"

swiftc -O -swift-version 5 -target arm64-apple-macos15.0 Link/*.swift App/*.swift UI/*.swift -o "$app/MacOS/Pass"
swiftc -O -swift-version 5 -target arm64-apple-macos15.0 -application-extension -parse-as-library -module-name PassShare \
    -Xlinker -e -Xlinker _NSExtensionMain Share/*.swift -o "$share/MacOS/PassShare"

cp Info.plist "$app/"
cp Share/Info.plist "$share/"
for one in "$app" "$share"; do
    cp icon/$icon.icns "$one/Resources/icon.icns"
    plutil -replace CFBundleShortVersionString -string "$version" "$one/Info.plist"
    plutil -replace CFBundleVersion -string "$version" "$one/Info.plist"
done
./sign.sh
