#!/bin/bash
# Pack the Player Controls module (brightness swipe, volume swipe, lock),
# signed with the OFFICIAL module key (../module-keys, never copied into
# any repo). Output: ../nx-test-kit/4-player-controls/player-controls-1.0.2.nx
# d8 34 crashes on newer javac output: on Windows run with
#   JAVAC="/c/Program Files/Java/jdk-17/bin/javac" TMPDIR=C:/... bash tools/pack-playercontrols-nx.sh
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT="$(pwd)"
MOD="$ROOT/modules-src/playercontrols"
KIT="$ROOT/../NexplayerModuleDevelopmentKit"
OUT="$ROOT/../nx-test-kit/4-player-controls"
KEY="$ROOT/../module-keys/vault-signing-private.pem"
PY="${PYTHON:-python}"
ANDROID_JAR="$ANDROID_HOME/platforms/android-34/android.jar"
BT="$ANDROID_HOME/build-tools/34.0.0"
if [ -x "$BT/d8" ]; then D8=("$BT/d8"); else D8=(cmd //c "$(cygpath -w "$BT/d8.bat")"); fi
HOST_SRC="app/src/main/java/neel/nex/player/modules/host"

if [ ! -f "$KEY" ]; then
  echo "ERROR: official module signing key not found: $KEY" >&2
  echo "Player Controls is an official module and must be signed with it." >&2
  exit 1
fi

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
mkdir -p "$WORK/classes" "$WORK/dex" "$OUT"

# Compile against the host contract only; the contract is never dexed.
"${JAVAC:-javac}" -encoding UTF-8 -cp "$ANDROID_JAR" -d "$WORK/classes" \
  "$HOST_SRC"/ModuleHost.java "$HOST_SRC"/NexModule*.java \
  "$MOD"/java/neel/nex/player/modules/playercontrols/*.java
mapfile -t CLASSES < <(find "$WORK/classes/neel/nex/player/modules/playercontrols" -name '*.class')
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
  "id": "neel.nex.playercontrols",
  "name": "Player Controls",
  "version": "1.0.2",
  "versionCode": 3,
  "contract": 1,
  "minHost": 77,
  "signing": 2,
  "entry": "neel.nex.player.modules.playercontrols.PlayerControlsModule",
  "author": "NexPlayer",
  "description": "Brightness and volume swipes on the player, and the lock button. Each can be switched off on its own.",
  "permissions": ["player-controls"],
  "features": [
    {"id": "brightness", "name": "Brightness swipe (left side of the screen)", "default": true},
    {"id": "volume", "name": "Volume swipe (right side of the screen)", "default": true},
    {"id": "lock", "name": "Lock button on the player", "default": true}
  ]
}
JSON

NX="$OUT/player-controls-1.0.2.nx"
rm -f "$NX"
"$PY" -I "$KIT/nxpack" sign "$P" --key "$KEY" --out "$NX" --v2
"$PY" -I "$KIT/nxpack" validate "$NX"
ls -l "$NX"
sha256sum "$NX"
