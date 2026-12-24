#!/bin/bash
# Pack Private Vault as vault-<version>.nx — compile against contract only,
# dex, manifest + author signature, zip as .nx.
# Output: ../vault-1.0.6.nx   Signing key: ../module-keys/ (outside source)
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
  modules-src/vault/java/neel/nex/player/modules/vault/*.java
find "$WORK/classes/neel/nex/player/modules/vault" -name '*.class' > "$WORK/list.txt"
"$D8" --classpath "$WORK/classes" --lib "$ANDROID_JAR" --min-api 23 --output "$WORK/dex" @"$WORK/list.txt"
cat > "$WORK/pkg/manifest.json" << 'JSON'
{
  "id": "neel.nex.vault",
  "name": "Private Vault",
  "version": "1.0.6",
  "versionCode": 7,
  "contract": 1,
  "minHost": 77,
  "signing": 2,
  "entry": "neel.nex.player.modules.vault.VaultModule",
  "author": "NexPlayer",
  "description": "Biometric-only encrypted private files. Hide local files and folders behind your fingerprint; restore returns them to their original place.",
  "permissions": ["biometric", "private-storage", "file-picker", "play-for-me", "item-menu"]
}
JSON
cp "$WORK/dex/classes.dex" "$WORK/pkg/classes.dex"
cp modules-src/vault/assets/icon.png "$WORK/pkg/icon.png"
cp modules-src/vault/assets/banner.png "$WORK/pkg/banner.png"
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
rm -f "$ROOT/../vault-1.0.6.nx"
(cd "$WORK/pkg" && zip -q -X "$ROOT/../vault-1.0.6.nx" manifest.json classes.dex icon.png banner.png publickey.der signature.bin $V2_ENTRY)
ls -l "$ROOT/../vault-1.0.6.nx"
sha256sum "$ROOT/../vault-1.0.6.nx"
unzip -l "$ROOT/../vault-1.0.6.nx"
