#!/bin/bash
# Builds the public browser demo of focus-owner into focus-owner/build/site
# (~/src/utils/site_app). The phone in it is invented; nothing real is read.
set -euo pipefail

cd "$(dirname "${BASH_SOURCE[0]}")/../focus-owner"
flutter build web --release --csp --no-web-resources-cdn --no-source-maps --no-wasm-dry-run \
    --base-href "${SITE_BASE:-/apps/phone-focus-mode/}" \
    --dart-define=SITE_APP=true -t lib/main_site.dart -o build/site

# The demo never reads the app's policy asset, which holds the owner's own
# app lists: ship an empty one.
echo '{}' >build/site/assets/assets/policy.json

# --no-source-maps still ships flutter.js.map, and the publisher refuses maps.
find build/site -name '*.map' -delete
