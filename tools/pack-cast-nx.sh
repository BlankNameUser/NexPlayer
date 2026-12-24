#!/bin/bash
# Pack the Cast module 3.0.2 — THIN ENABLER ONLY (host
# 6.0.2/code107, minHost 107). ALL Cast code lives in the
# host APK: discovery, Displays dialog, module page,
# player overlay, routing and the libVLC renderer engine
# (vlc-renderer, sout chromecast). This .nx only turns it
# on: it declares the "cast" + "home-actions" permissions
# and the "cast-home" feature, carries the cast icons
# inside the signed package (make_art.py: icon.png +
# assets/cast.png outline glyph; connected =
# same glyph blue-tinted by host, 5.4.18), and its single entry class implements
# NexModule/NexModuleHomeActions with no discovery, UI,
# state or playback logic. Host Cast is dormant without
# this module installed and its feature on (no Home icon
# beside Refresh, no Displays, no routing).
# Signed with the OFFICIAL module key (../module-keys,
# never copied into any repo), signature v2.
# Output: ../nx-test-kit/12-cast/cast-3.0.2.nx
# minHost 107: live play/pause icon sync (controller +
# notification, animated every change) is a host 6.0.2
# feature; 8s idle black came with 6.0.1. Old modules keep working:
# contract unchanged, only version/minHost moved.
# Install host first, then this.
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT="$(pwd)"
MOD="$ROOT/modules-src/cast"
KIT="$ROOT/../NexplayerModuleDevelopmentKit"
OUT="$ROOT/../nx-test-kit/12-cast"
KEY="$ROOT/../module-keys/vault-signing-private.pem"
PY="${PYTHON:-python}"
[ -n "${ANDROID_HOME:-}" ] || { echo "ERROR: set ANDROID_HOME (Android SDK folder)" >&2; exit 1; }
ANDROID_JAR="$ANDROID_HOME/platforms/android-34/android.jar"
BT="$ANDROID_HOME/build-tools/34.0.0"
if [ -x "$BT/d8" ]; then D8=("$BT/d8"); else D8=(cmd //c "$(cygpath -w "$BT/d8.bat")"); fi
HOST_SRC="app/src/main/java/neel/nex/player/modules/host"

if [ ! -f "$KEY" ]; then
  echo "ERROR: official module signing key not found: $KEY" >&2
  echo "Cast is an official module and must be signed with it." >&2
  exit 1
fi

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
mkdir -p "$WORK/classes" "$WORK/dex" "$OUT"

# Compile against the host contract; it is not dexed.
COMPILE_CP="$ANDROID_JAR"
"${JAVAC:-javac}" -encoding UTF-8 -cp "$COMPILE_CP" -d "$WORK/classes" \
  "$HOST_SRC"/ModuleHost.java "$HOST_SRC"/NexModule*.java \
  "$MOD"/java/neel/nex/player/modules/cast/*.java
mapfile -t CLASSES < <(find "$WORK/classes/neel/nex/player/modules/cast" -name '*.class')
W() { cygpath -w "$1" 2>/dev/null || echo "$1"; }
D8_ARGS=(--classpath "$(W "$WORK/classes")" --lib "$(W "$ANDROID_JAR")" --min-api 24 --output "$(W "$WORK/dex")")
for c in "${CLASSES[@]}"; do D8_ARGS+=("$(W "$c")"); done
"${D8[@]}" "${D8_ARGS[@]}"

P="$WORK/pkg"
mkdir -p "$P"
cp "$WORK/dex/classes.dex" "$P/classes.dex"
"$PY" -I "$MOD/make_art.py" "$P" >/dev/null
cat > "$P/manifest.json" << 'JSON'
{
  "id": "neel.nex.cast",
  "name": "Cast",
  "version": "3.0.2",
  "versionCode": 35,
  "contract": 1,
  "minHost": 107,
  "signing": 2,
  "entry": "neel.nex.player.modules.cast.CastModule",
  "author": "NexPlayer",
  "description": "Cast to a Chromecast or a TV with Chromecast built-in on the same Wi-Fi: tap the cast icon in any header, pick your TV in Displays, then play any file normally (or Send to TV) and it plays on the TV.",
  "permissions": ["cast", "home-actions"],
  "features": [
    {"id": "cast-home", "name": "Cast icon in headers", "default": true}
  ]
}
JSON

NX="$OUT/cast-3.0.2.nx"
rm -f "$NX"
"$PY" -I "$KIT/nxpack" sign "$P" --key "$KEY" --out "$NX" --v2
"$PY" -I "$KIT/nxpack" validate "$NX"
ls -l "$NX"
sha256sum "$NX"
