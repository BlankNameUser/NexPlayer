#!/bin/bash
# Pack the Hook Probe TEST module (never published) in three variants:
#   hookprobe-1.1.0.nx            id neel.nex.hookprobe: every 5.1 hook,
#                                 with the permissions they need
#   hookprobe-noperm-1.1.0.nx     id neel.nex.hookprobe.noperm: same code,
#                                 no permissions -> host must ignore it
#   hookprobe-futurehost-1.1.0.nx minHost 999 -> host must refuse install
# Signed with a throwaway dev key in modules-src/hookprobe/.dev-key/
# (git-ignored), never the official module key. Packed and validated by
# the ModuleKit's nxpack. Output: ../nx-test-kit/3-phase2-hooks/
# d8 34 crashes on newer javac output: on Windows run with
#   JAVAC="/c/Program Files/Java/jdk-17/bin/javac" TMPDIR=C:/... bash tools/pack-hookprobe-nx.sh
set -euo pipefail
cd "$(dirname "$0")/.."
ROOT="$(pwd)"
MOD="$ROOT/modules-src/hookprobe"
KIT="$ROOT/../NexplayerModuleDevelopmentKit"
OUT="$ROOT/../nx-test-kit/3-phase2-hooks"
PY="${PYTHON:-python}"
ANDROID_JAR="$ANDROID_HOME/platforms/android-34/android.jar"
BT="$ANDROID_HOME/build-tools/34.0.0"
if [ -x "$BT/d8" ]; then D8=("$BT/d8"); else D8=(cmd //c "$(cygpath -w "$BT/d8.bat")"); fi
HOST_SRC="app/src/main/java/neel/nex/player/modules/host"

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT
mkdir -p "$WORK/classes" "$WORK/dex" "$OUT"

# Compile against the host contract only; the contract is never dexed.
"${JAVAC:-javac}" -encoding UTF-8 -cp "$ANDROID_JAR" -d "$WORK/classes" \
  "$HOST_SRC/ModuleHost.java" "$HOST_SRC/NexModule.java" \
  "$HOST_SRC/NexModulePlayerControls.java" "$HOST_SRC/NexModuleBrowser.java" \
  "$HOST_SRC/NexModuleSettings.java" \
  "$MOD"/java/neel/nex/player/modules/hookprobe/*.java
mapfile -t CLASSES < <(find "$WORK/classes/neel/nex/player/modules/hookprobe" -name '*.class')
W() { cygpath -w "$1" 2>/dev/null || echo "$1"; }
D8_ARGS=(--classpath "$(W "$WORK/classes")" --lib "$(W "$ANDROID_JAR")" --min-api 23 --output "$(W "$WORK/dex")")
for c in "${CLASSES[@]}"; do D8_ARGS+=("$(W "$c")"); done
"${D8[@]}" "${D8_ARGS[@]}"

"$PY" -I "$MOD/make_icons.py" "$WORK/icons" >/dev/null

KEY="$MOD/.dev-key/hookprobe-private.pem"
if [ ! -f "$KEY" ]; then
  mkdir -p "$MOD/.dev-key"
  openssl genrsa -out "$KEY" 3072 2>/dev/null
  echo "generated throwaway dev key $KEY"
fi

# pack <file-suffix> <id> <name> <minHost> <permissions-json>
pack() {
  local P="$WORK/pkg-$1"
  mkdir -p "$P/assets"
  cp "$WORK/dex/classes.dex" "$P/classes.dex"
  cp "$WORK/icons/"*.png "$P/assets/"
  cp "$KIT/templates/hello-module/icon.png" "$KIT/templates/hello-module/banner.png" "$P/"
  cat > "$P/manifest.json" << JSON
{
  "id": "$2",
  "name": "$3",
  "version": "1.1.0",
  "versionCode": 2,
  "contract": 1,
  "minHost": $4,
  "signing": 2,
  "entry": "neel.nex.player.modules.hookprobe.HookProbeModule",
  "author": "NexPlayer test",
  "description": "TEST ONLY. Exercises every NexPlayer 5.1 module hook and logs what it sees. Do not publish.",
  "accent": "#8A6BBE",
  "permissions": $5,
  "features": [
    {"id": "swipe", "name": "Probe swipes (left: brightness, right: volume)", "default": true},
    {"id": "buttons", "name": "Probe buttons (+10 s, subtitle, lock in its usual place)", "default": true},
    {"id": "listing", "name": "Probe folder listing (hide 'hideme', badge .mkv)", "default": true}
  ]
}
JSON
  local NX="$OUT/hookprobe$1-1.1.0.nx"
  rm -f "$NX"
  "$PY" -I "$KIT/nxpack" sign "$P" --key "$KEY" --out "$NX" --v2
  "$PY" -I "$KIT/nxpack" validate "$NX"
}

pack ""            neel.nex.hookprobe        "Hook Probe (test)"                 77  '["player-controls", "player-events", "listing"]'
pack "-noperm"     neel.nex.hookprobe.noperm "Hook Probe, no permissions (test)" 77  '[]'
pack "-futurehost" neel.nex.hookprobe.future "Hook Probe, needs future app (test)" 999 '["player-controls", "player-events", "listing"]'
ls -l "$OUT"
