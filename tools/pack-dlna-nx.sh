#!/bin/bash
# Pack the DLNA module (media servers in Network; host 5.3),
# signed with the OFFICIAL module key (../module-keys, never copied into
# any repo). Output: ../nx-test-kit/11-dlna/dlna-1.0.2.nx
# d8 34 crashes on newer javac output: on Windows run with
#   JAVAC="/c/Program Files/Java/jdk-17/bin/javac" TMPDIR=C:/... bash tools/pack-dlna-nx.sh
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT="$(pwd)"
MOD="$ROOT/modules-src/dlna"
KIT="$ROOT/../NexplayerModuleDevelopmentKit"
OUT="$ROOT/../nx-test-kit/11-dlna"
KEY="$ROOT/../module-keys/vault-signing-private.pem"
PY="${PYTHON:-python}"
[ -n "${ANDROID_HOME:-}" ] || { echo "ERROR: set ANDROID_HOME (Android SDK folder)" >&2; exit 1; }
ANDROID_JAR="$ANDROID_HOME/platforms/android-34/android.jar"
BT="$ANDROID_HOME/build-tools/34.0.0"
if [ -x "$BT/d8" ]; then D8=("$BT/d8"); else D8=(cmd //c "$(cygpath -w "$BT/d8.bat")"); fi
HOST_SRC="app/src/main/java/neel/nex/player/modules/host"

if [ ! -f "$KEY" ]; then
  echo "ERROR: official module signing key not found: $KEY" >&2
  echo "DLNA is an official module and must be signed with it." >&2
  exit 1
fi

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
mkdir -p "$WORK/classes" "$WORK/dex" "$OUT"

# Compile against the host contract only; the contract is never dexed.
"${JAVAC:-javac}" -encoding UTF-8 -cp "$ANDROID_JAR" -d "$WORK/classes" \
  "$HOST_SRC"/ModuleHost.java "$HOST_SRC"/NexModule*.java \
  "$MOD"/java/neel/nex/player/modules/dlna/*.java
mapfile -t CLASSES < <(find "$WORK/classes/neel/nex/player/modules/dlna" -name '*.class')
W() { cygpath -w "$1" 2>/dev/null || echo "$1"; }
D8_ARGS=(--classpath "$(W "$WORK/classes")" --lib "$(W "$ANDROID_JAR")" --min-api 23 --output "$(W "$WORK/dex")")
for c in "${CLASSES[@]}"; do D8_ARGS+=("$(W "$c")"); done
"${D8[@]}" "${D8_ARGS[@]}"

P="$WORK/pkg"
mkdir -p "$P"
cp "$WORK/dex/classes.dex" "$P/classes.dex"
"$PY" -I "$MOD/make_art.py" "$P" >/dev/null
# Module icon lives in the .nx: 96px white alpha-mask glyph,
# host tints it per theme (overrides make_art accent icon;
# banner.png from make_art stays). Signed via nxpack sign.
cp "$MOD/assets/icon.png" "$P/icon.png"
cat > "$P/manifest.json" << 'JSON'
{
  "id": "neel.nex.dlna",
  "name": "DLNA",
  "version": "1.0.2",
  "versionCode": 3,
  "contract": 1,
  "minHost": 79,
  "signing": 2,
  "entry": "neel.nex.player.modules.dlna.DlnaModule",
  "author": "NexPlayer",
  "description": "DLNA media servers on your Wi-Fi, right in Network: Jellyfin, Plex, a NAS, a TV or a PC. Browse and play them like any folder.",
  "permissions": ["lan-media"],
  "features": [
    {"id": "servers", "name": "DLNA servers in Network", "default": true}
  ]
}
JSON

NX="$OUT/dlna-1.0.2.nx"
rm -f "$NX"
"$PY" -I "$KIT/nxpack" sign "$P" --key "$KEY" --out "$NX" --v2
"$PY" -I "$KIT/nxpack" validate "$NX"
ls -l "$NX"
sha256sum "$NX"
