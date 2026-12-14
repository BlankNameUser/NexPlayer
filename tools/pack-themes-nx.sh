#!/bin/bash
# Pack Themes (Akatsuki) as akatsuki-theme-<version>.nx — compile
# against contract only, dex, manifest + signed assets, zip as .nx.
# Signature covers manifest+dex+icon+banner+assets in sorted
# bare-name order (cloud.png, shuriken.png, wallpaper.jpg).
# Output: ../akatsuki-theme-1.0.2.nx  Signing key: ../module-keys/
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT="$(pwd)"
source ~/workspace/android/env.sh >/dev/null 2>&1 || true
ANDROID_JAR="$ANDROID_HOME/platforms/android-34/android.jar"
D8="$ANDROID_HOME/build-tools/34.0.0/d8"
KEY_DIR="$ROOT/../module-keys"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
mkdir -p "$WORK/classes" "$WORK/dex" "$WORK/pkg/assets"
javac -encoding UTF-8 -cp "$ANDROID_JAR" -d "$WORK/classes" \
  app/src/main/java/neel/nex/player/modules/host/ModuleHost.java \
  app/src/main/java/neel/nex/player/modules/host/NexModule.java \
  modules-src/themes/java/neel/nex/player/modules/themes/*.java
find "$WORK/classes/neel/nex/player/modules/themes" -name '*.class' > "$WORK/list.txt"
"$D8" --classpath "$WORK/classes" --lib "$ANDROID_JAR" --min-api 23 --output "$WORK/dex" @"$WORK/list.txt"
cat > "$WORK/pkg/manifest.json" << 'JSON'
{
  "id": "neel.nex.themes",
  "name": "Themes",
  "version": "1.0.2",
  "versionCode": 3,
  "contract": 1,
  "entry": "neel.nex.player.modules.themes.ThemesModule",
  "author": "NexPlayer",
  "description": "Module themes for the whole player. Akatsuki: red-moon wallpaper, frosted maroon glass with blur intensity slider and solid mode, cloud and shuriken icons on every screen.",
  "accent": "#C1272D",
  "permissions": ["theme", "private-storage"]
}
JSON
cp "$WORK/dex/classes.dex" "$WORK/pkg/classes.dex"
cp modules-src/themes/assets/icon.png "$WORK/pkg/icon.png"
cp modules-src/themes/assets/banner.png "$WORK/pkg/banner.png"
cp modules-src/themes/assets/cloud.png "$WORK/pkg/assets/cloud.png"
cp modules-src/themes/assets/shuriken.png "$WORK/pkg/assets/shuriken.png"
cp modules-src/themes/assets/wallpaper.jpg "$WORK/pkg/assets/wallpaper.jpg"
cp "$KEY_DIR/vault-signing-public.der" "$WORK/pkg/publickey.der"
cat "$WORK/pkg/manifest.json" "$WORK/pkg/classes.dex" "$WORK/pkg/icon.png" "$WORK/pkg/banner.png" \
    "$WORK/pkg/assets/cloud.png" "$WORK/pkg/assets/shuriken.png" "$WORK/pkg/assets/wallpaper.jpg" \
  | openssl dgst -sha256 -sign "$KEY_DIR/vault-signing-private.pem" \
  > "$WORK/pkg/signature.bin"
# Signature v2 (names + lengths signed). Opt-in: NX_SIGN_V2=1; the
# package then needs a NexPlayer with the v2 verifier (after 5.0.21).
V2_ENTRY=""
if [ "${NX_SIGN_V2:-0}" = 1 ]; then
  bash "$ROOT/tools/nx-sign-v2.sh" "$WORK/pkg" "$KEY_DIR/vault-signing-private.pem"
  V2_ENTRY=signature-v2.bin
fi
rm -f "$ROOT/../akatsuki-theme-1.0.2.nx"
(cd "$WORK/pkg" && zip -q -X "$ROOT/../akatsuki-theme-1.0.2.nx" manifest.json classes.dex icon.png banner.png assets/cloud.png assets/shuriken.png assets/wallpaper.jpg publickey.der signature.bin $V2_ENTRY)
ls -l "$ROOT/../akatsuki-theme-1.0.2.nx"
sha256sum "$ROOT/../akatsuki-theme-1.0.2.nx"
unzip -l "$ROOT/../akatsuki-theme-1.0.2.nx"
