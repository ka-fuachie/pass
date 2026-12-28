#!/bin/sh
# Uses mac/out/Pass.app like a person would, and puts pictures into shots/. Build the app first. Needs a Mac with Java.
set -e
cd "$(dirname "$0")/../.."
swiftc -O -swift-version 5 check/mac/hands.swift -o /tmp/pass-hands
if [ "$GITHUB_ACTIONS" = true ]; then check/mac/allow.sh; fi
phone/gradlew -q -p phone :link:mac
