#!/bin/bash
# Pack SMB Server as smb-server-1.0.1.nx — compile against contract only,
# dex, manifest + author signature, zip as .nx.
# Output: ../smb-server-1.0.1.nx   Signing key: ../module-keys/ (official key reuse)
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
  modules-src/smbserver/java/neel/nex/player/modules/smbserver/*.java
find "$WORK/classes/neel/nex/player/modules/smbserver" -name '*.class' > "$WORK/list.txt"
"$D8" --classpath "$WORK/classes" --lib "$ANDROID_JAR" --min-api 23 --output "$WORK/dex" @"$WORK/list.txt"
cat > "$WORK/pkg/manifest.json" << 'JSON'
{
  "id": "neel.nex.smbserver",
  "name": "SMB Server",
  "version": "1.0.1",
  "versionCode": 2,
  "contract": 1,
  "entry": "neel.nex.player.modules.smbserver.SmbServerModule",
  "author": "NexPlayer",
  "description": "Share one folder on your Wi-Fi over SMB 2.1 (port 1445). Username/password, signing, read-only by default.",
  "accent": "#BD6868",
  "permissions": ["lan-server", "foreground-service", "folder-picker", "network-state", "private-storage"]
}
JSON
cp "$WORK/dex/classes.dex" "$WORK/pkg/classes.dex"
cp modules-src/smbserver/assets/icon.png "$WORK/pkg/icon.png"
cp modules-src/smbserver/assets/banner.png "$WORK/pkg/banner.png"
cp "$KEY_DIR/vault-signing-public.der" "$WORK/pkg/publickey.der"
cat "$WORK/pkg/manifest.json" "$WORK/pkg/classes.dex" "$WORK/pkg/icon.png" "$WORK/pkg/banner.png" \
  | openssl dgst -sha256 -sign "$KEY_DIR/vault-signing-private.pem" \
  > "$WORK/pkg/signature.bin"
# Signature v2 (names + lengths signed). Opt-in: NX_SIGN_V2=1; the
# package then needs a NexPlayer with the v2 verifier (after 5.0.21).
V2_ENTRY=""
if [ "${NX_SIGN_V2:-0}" = 1 ]; then
  bash "$ROOT/tools/nx-sign-v2.sh" "$WORK/pkg" "$KEY_DIR/vault-signing-private.pem"
  V2_ENTRY=signature-v2.bin
fi
rm -f "$ROOT/../smb-server-1.0.1.nx"
(cd "$WORK/pkg" && zip -q -X "$ROOT/../smb-server-1.0.1.nx" manifest.json classes.dex icon.png banner.png publickey.der signature.bin $V2_ENTRY)
ls -l "$ROOT/../smb-server-1.0.1.nx"
sha256sum "$ROOT/../smb-server-1.0.1.nx"
unzip -l "$ROOT/../smb-server-1.0.1.nx"
