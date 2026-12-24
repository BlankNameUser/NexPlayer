#!/bin/bash
# Pack NexPlayer Theme (neutral theme builder) as
# nexplayer-theme-<version>.nx — compile against contract only,
# dex, manifest + icon/banner, zip as .nx. Nothing is preloaded:
# no assets/ entries ship, the user loads their own wallpaper
# and icons at runtime. Signature covers manifest+dex+icon+banner.
# Output: ../nexplayer-theme-1.0.6.nx  Signing key: ../module-keys/
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT="$(pwd)"
source ~/workspace/android/env.sh >/dev/null 2>&1 || true
ANDROID_JAR="$ANDROID_HOME/platforms/android-34/android.jar"
D8="$ANDROID_HOME/build-tools/34.0.0/d8"
KEY_DIR="$ROOT/../module-keys"
WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
mkdir -p "$WORK/classes" "$WORK/dex" "$WORK/pkg"
javac -encoding UTF-8 -cp "$ANDROID_JAR" -d "$WORK/classes" \
  app/src/main/java/neel/nex/player/modules/host/ModuleHost.java \
  app/src/main/java/neel/nex/player/modules/host/NexModule.java \
  modules-src/nexplayertheme/java/neel/nex/player/modules/nxtheme/*.java
find "$WORK/classes/neel/nex/player/modules/nxtheme" -name '*.class' > "$WORK/list.txt"
"$D8" --classpath "$WORK/classes" --lib "$ANDROID_JAR" --min-api 23 --output "$WORK/dex" @"$WORK/list.txt"
cat > "$WORK/pkg/manifest.json" << 'JSON'
{
  "id": "neel.nex.playertheme",
  "name": "NexPlayer Theme",
  "version": "1.0.6",
  "versionCode": 7,
  "contract": 1,
  "minHost": 77,
  "signing": 2,
  "entry": "neel.nex.player.modules.nxtheme.ThemeModule",
  "author": "NexPlayer",
  "description": "Build your own theme: pick a wallpaper and icons, tune colours and glass blur, preview live, and apply it across the player. Nothing is preloaded.",
  "permissions": ["theme", "private-storage"]
}
JSON
cp "$WORK/dex/classes.dex" "$WORK/pkg/classes.dex"
cp modules-src/nexplayertheme/assets/icon.png "$WORK/pkg/icon.png"
cp modules-src/nexplayertheme/assets/banner.png "$WORK/pkg/banner.png"
cp "$KEY_DIR/vault-signing-public.der" "$WORK/pkg/publickey.der"
cat "$WORK/pkg/manifest.json" "$WORK/pkg/classes.dex" "$WORK/pkg/icon.png" "$WORK/pkg/banner.png" \
  | openssl dgst -sha256 -sign "$KEY_DIR/vault-signing-private.pem" \
  > "$WORK/pkg/signature.bin"
# Signature v2 (names + lengths signed). Opt-in: NX_SIGN_V2=1; the
# package then needs a NexPlayer with the v2 verifier (after 5.0.21).
V2_ENTRY=""
if [ "${NX_SIGN_V2:-1}" = 1 ]; then
  bash "$ROOT/tools/nx-sign-v2.sh" "$WORK/pkg" "$KEY_DIR/vault-signing-private.pem"
  V2_ENTRY=signature-v2.bin
fi
rm -f "$ROOT/../nexplayer-theme-1.0.6.nx"
(cd "$WORK/pkg" && zip -q -X "$ROOT/../nexplayer-theme-1.0.6.nx" manifest.json classes.dex icon.png banner.png publickey.der signature.bin $V2_ENTRY)
ls -l "$ROOT/../nexplayer-theme-1.0.6.nx"
sha256sum "$ROOT/../nexplayer-theme-1.0.6.nx"
unzip -l "$ROOT/../nexplayer-theme-1.0.6.nx"
