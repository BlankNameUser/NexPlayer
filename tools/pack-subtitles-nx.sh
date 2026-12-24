#!/bin/bash
# Pack the Subtitles module (OpenSubtitles downloads in the player's
# Audio & Subtitles panel, auto re-attach),
# signed with the OFFICIAL module key (../module-keys, never copied into
# any repo). Output: ../nx-test-kit/5-subtitles/subtitles-1.0.2.nx
# d8 34 crashes on newer javac output: on Windows run with
#   JAVAC="/c/Program Files/Java/jdk-17/bin/javac" TMPDIR=C:/... bash tools/pack-subtitles-nx.sh
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT="$(pwd)"
MOD="$ROOT/modules-src/subtitles"
KIT="$ROOT/../NexplayerModuleDevelopmentKit"
OUT="$ROOT/../nx-test-kit/5-subtitles"
KEY="$ROOT/../module-keys/vault-signing-private.pem"
PY="${PYTHON:-python}"
[ -n "${ANDROID_HOME:-}" ] || { echo "ERROR: set ANDROID_HOME (Android SDK folder)" >&2; exit 1; }
ANDROID_JAR="$ANDROID_HOME/platforms/android-34/android.jar"
BT="$ANDROID_HOME/build-tools/34.0.0"
if [ -x "$BT/d8" ]; then D8=("$BT/d8"); else D8=(cmd //c "$(cygpath -w "$BT/d8.bat")"); fi
HOST_SRC="app/src/main/java/neel/nex/player/modules/host"

if [ ! -f "$KEY" ]; then
  echo "ERROR: official module signing key not found: $KEY" >&2
  echo "Subtitles is an official module and must be signed with it." >&2
  exit 1
fi

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
mkdir -p "$WORK/classes" "$WORK/dex" "$OUT"

# Compile against the host contract only; the contract is never dexed.
"${JAVAC:-javac}" -encoding UTF-8 -cp "$ANDROID_JAR" -d "$WORK/classes" \
  "$HOST_SRC"/ModuleHost.java "$HOST_SRC"/NexModule*.java \
  "$MOD"/java/neel/nex/player/modules/subtitles/*.java
mapfile -t CLASSES < <(find "$WORK/classes/neel/nex/player/modules/subtitles" -name '*.class')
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
  "id": "neel.nex.subtitles",
  "name": "Subtitles",
  "version": "1.0.2",
  "versionCode": 3,
  "contract": 1,
  "minHost": 77,
  "signing": 2,
  "entry": "neel.nex.player.modules.subtitles.SubtitlesModule",
  "author": "NexPlayer",
  "description": "Search and download subtitles from OpenSubtitles in the player, with your own free API key.",
  "permissions": ["player-controls", "player-events"],
  "features": [
    {"id": "download", "name": "Download subtitles (Audio & Subtitles panel)", "default": true},
    {"id": "auto-attach", "name": "Use the downloaded subtitle again next time", "default": true}
  ]
}
JSON

NX="$OUT/subtitles-1.0.2.nx"
rm -f "$NX"
"$PY" -I "$KIT/nxpack" sign "$P" --key "$KEY" --out "$NX" --v2
"$PY" -I "$KIT/nxpack" validate "$NX"
ls -l "$NX"
sha256sum "$NX"
