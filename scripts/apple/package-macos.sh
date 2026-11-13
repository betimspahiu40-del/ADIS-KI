#!/usr/bin/env bash
set -euo pipefail
# Run from clients/flutter on macOS. Unsigned packages are explicitly named.
app=$(find build/macos/Build/Products/Release -maxdepth 1 -name '*.app' -type d -print -quit)
test -n "$app"
mkdir -p build/apple-packages
ditto -c -k --sequesterRsrc --keepParent "$app" build/apple-packages/ADIS-KI-macOS-0.4.0-unsigned.app.zip
hdiutil create -volname 'ADIS KI' -srcfolder "$app" -ov -format UDZO build/apple-packages/ADIS-KI-macOS-0.4.0-unsigned.dmg
pkgbuild --component "$app" --install-location /Applications build/apple-packages/ADIS-KI-macOS-0.4.0-unsigned.pkg
