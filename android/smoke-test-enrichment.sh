#!/usr/bin/env bash
set -euo pipefail

adb install android/app/build/outputs/apk/androidTest/release/app-release-androidTest.apk
result=$(adb shell am instrument -w -r \
    org.cismypa.gpxpoienricher.test/com.gpxpoienricher.ReleaseEnrichmentTest)
printf '%s\n' "$result"
if ! printf '%s\n' "$result" | tr -d '\r' | grep -Fxq 'INSTRUMENTATION_RESULT: release-enrichment=passed'; then
    echo "Release enrichment smoke test failed" >&2
    exit 1
fi
