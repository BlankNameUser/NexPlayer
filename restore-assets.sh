#!/bin/bash
# Restores binary assets stored base64-encoded in binary-assets/.
# Mirrored paths (binary-assets/<path>.b64) decode back to <path>;
# legacy flat names decode to their historical locations.
# Run once after cloning, before building.
set -e
cd "$(dirname "$0")"
decode() { mkdir -p "$(dirname "$2")"; base64 -d "binary-assets/$1" > "$2"; }
# Mirrored assets (launcher variants, module artwork, generic icon, ...)
find binary-assets -name '*.b64' -type f | while read -r f; do
  rel="${f#binary-assets/}"
  case "$rel" in
    */*) decode "$rel" "${rel%.b64}" ;;
  esac
done
# Legacy flat assets
decode ic_launcher_foreground.png.b64 app/src/main/res/drawable/ic_launcher_foreground.png
decode ic_launcher_background.png.b64 app/src/main/res/drawable/ic_launcher_background.png
decode ic_launcher-mdpi.png.b64 app/src/main/res/mipmap-mdpi/ic_launcher.png
decode ic_launcher-hdpi.png.b64 app/src/main/res/mipmap-hdpi/ic_launcher.png
decode ic_launcher-xhdpi.png.b64 app/src/main/res/mipmap-xhdpi/ic_launcher.png
decode ic_launcher-xxhdpi.png.b64 app/src/main/res/mipmap-xxhdpi/ic_launcher.png
decode ic_launcher-xxxhdpi.png.b64 app/src/main/res/mipmap-xxxhdpi/ic_launcher.png
decode gradle-wrapper.jar.b64 gradle/wrapper/gradle-wrapper.jar
chmod +x gradlew
echo "Assets restored."
