#!/bin/sh
# Uses the app on the Android emulator that is running, and puts pictures into shots/.
cd "$(dirname "$0")/../.." && phone/gradlew -q -p phone :link:phone
