#!/bin/bash
# Lets the check press things and take pictures. It changes what macOS allows behind its back, so only on GitHub's Macs, which
# are thrown away afterwards.
set -euo pipefail
[ "${GITHUB_ACTIONS:-}" = true ] || { echo "Only on GitHub. On your own Mac, allow it in System Settings, Privacy & Security, Accessibility."; exit 1; }
for who in /bin/bash /bin/sh /tmp/pass-hands "$(/usr/libexec/java_home 2>/dev/null || echo "$JAVA_HOME")/bin/java" "$JAVA_HOME/bin/java"; do
  for what in kTCCServiceAccessibility kTCCServicePostEvent kTCCServiceScreenCapture; do
    sudo sqlite3 "/Library/Application Support/com.apple.TCC/TCC.db" "INSERT OR REPLACE INTO access (service, client, client_type, auth_value, auth_reason, auth_version, indirect_object_identifier_type, indirect_object_identifier, flags) VALUES ('$what', '$who', 1, 2, 3, 1, 0, 'UNUSED', 0)"
  done
done
sudo killall tccd 2>/dev/null || true
killall tccd 2>/dev/null || true
