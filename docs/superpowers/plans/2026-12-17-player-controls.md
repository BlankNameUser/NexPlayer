# Player Controls Module Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Ship `player-controls-1.0.0.nx` (brightness swipe, volume swipe, lock in the player's lock spot) and make the phone player show no lock button unless a module fills that spot.

**Architecture:** Host change is one rule in `PlayerModuleSlots` (which host tools are hidden by default) applied in `PlayerModuleControls.refreshToolButtons`. The module is a `NexModulePlayerControls` entry class plus a pure `ControlsMath` helper, compiled into the app's unit-test source set like the other modules, packed and signed by a `tools/pack-playercontrols-nx.sh` modelled on `tools/pack-hookprobe-nx.sh` but with the official key.

**Tech Stack:** Java 8-level Android code, JUnit 4 (app unit tests), d8 34, Kit `nxpack` (Python), openssl.

**Spec:** `docs/superpowers/specs/2026-12-17-player-controls-design.md`

## Global Constraints

- Module id `neel.nex.playercontrols`, version `1.0.0`, versionCode `1`, contract `1`, `"minHost": 77`, `"signing": 2`, permissions `["player-controls"]` only.
- Features (ids exact, all `"default": true`): `brightness`, `volume`, `lock`; names <= 64 chars.
- Signed with `../module-keys/vault-signing-private.pem` (official key). Never copy the key into any repo.
- Module code imports only `neel.nex.player.modules.host.*` contract types plus Android/Java APIs.
- Brightness: window-only via `playerSetBrightness`, floor 1 %, full video height = full 0..100 %.
- Volume: `AudioManager.STREAM_MUSIC`, 0..max, full height = full range, flags `0` (no system volume UI). No boost.
- Lock: `new ToolButton("lock", <label>, null, "lock", TOOL_LOCK)`; tap calls `playerSetInputLocked(player, true)`.
- Phone player: `lock` host tool hidden unless replaced. TV (`TvUtil.isTelevision`): unchanged, lock shown.
- Packing on Windows: `JAVAC="/c/Program Files/Java/jdk-17/bin/javac"`, `TMPDIR` in `C:/` form.
- Commits local only, no push; no Claude co-author lines; never commit `MODULES_PLAN.md` or the MobSF PDF.

## Review Focus

1. Swipe that starts at volume 0 or max, or brightness 1 % or 100 %, then keeps going: must clamp, never wrap or throw (ControlsMath tests).
2. `getStreamMaxVolume` returning 0 (some devices/profiles): bar shows 0, no divide-by-zero (ControlsMath test).
3. Brightness with the window following the system (`playerBrightness` returns the system level) or unknown (`-1`): start from 0.5 when unknown (ControlsMath test).
4. Modules turned off in Settings, or the module deleted: phone player shows no lock and no leftover module button after returning to the player (PlayerModuleSlots test + device check).
5. Lock feature switched off while the player is locked: the host unlock icon still unlocks (host-owned; device check only).

---

### Task 1: Phone player hides its own lock unless a module fills the spot

**Files:**
- Modify: `app/src/main/java/neel/nex/player/PlayerModuleSlots.java`
- Modify: `app/src/main/java/neel/nex/player/PlayerModuleControls.java`
- Test: `app/src/test/java/neel/nex/player/PlayerModuleSlotsTest.java`

**Interfaces:**
- Produces: `static boolean PlayerModuleSlots.hostToolShown(String tool, boolean tv, boolean replaced)`

- [ ] **Step 1: Write the failing tests**

```java
@Test public void phoneLockHiddenUnlessReplaced() {
    assertFalse(PlayerModuleSlots.hostToolShown("lock", false, false));
    assertFalse(PlayerModuleSlots.hostToolShown("lock", false, true)); // module button shows instead
    assertTrue(PlayerModuleSlots.hostToolShown("lock", true, false));  // TV keeps it
    assertTrue(PlayerModuleSlots.hostToolShown("aspect", false, false));
    assertFalse(PlayerModuleSlots.hostToolShown("aspect", false, true));
}
```

- [ ] **Step 2: Run it, expect FAIL** — `./gradlew testDebugUnitTest --tests "neel.nex.player.PlayerModuleSlotsTest"`: compile error, `hostToolShown` missing.

- [ ] **Step 3: Implement `hostToolShown`** — replaced → false; `"lock"` on phone → false; otherwise true. Then in `refreshToolButtons` set each host tool's visibility from it, computed **before** the `entries.isEmpty()` early return (so Modules-off phones also hide the lock). `PlayerModuleControls` learns `tv` from `TvUtil.isTelevision(player)` once in the constructor (store a `final boolean tv` field before the early `return`).

- [ ] **Step 4: Run the test class, expect PASS.**

- [ ] **Step 5: Update docs** — `MODULE_BOUNDARY.md` 5.1 section: replace "The host's own lock button stays until the player-controls module ships." with "Phones: the host lock button is hidden unless a module replaces it (player-controls module); TV keeps it."

- [ ] **Step 6: Commit** — `git add` the three files + `MODULE_BOUNDARY.md`; message "Player: phone lock button only via a module (TV unchanged)".

### Task 2: Player Controls module code

**Files:**
- Create: `modules-src/playercontrols/java/neel/nex/player/modules/playercontrols/ControlsMath.java`
- Create: `modules-src/playercontrols/java/neel/nex/player/modules/playercontrols/PlayerControlsModule.java`
- Modify: `app/build.gradle` (add `'../modules-src/playercontrols/java'` to test `java.srcDirs`)
- Test: `app/src/test/java/neel/nex/player/modules/playercontrols/PlayerControlsGuardTest.java`

**Interfaces:**
- Produces: `final class ControlsMath` with
  - `static float brightness(float start, float fraction)` — `start < 0` → 0.5; result clamped to `[0.01, 1]`.
  - `static int volume(int start, int max, float fraction)` — `round(start + fraction*max)` clamped to `[0, max]`; `max <= 0` → 0.
  - `static float volumeLevel(int vol, int max)` — `max <= 0` → 0f, else `vol/(float)max`.
- Produces: `PlayerControlsModule implements NexModulePlayerControls`, constants `F_BRIGHTNESS="brightness"`, `F_VOLUME="volume"`, `F_LOCK="lock"`.

- [ ] **Step 1: Write the failing tests**

```java
@Test public void brightnessMath() {
    assertEquals(0.5f, ControlsMath.brightness(-1f, 0f), 1e-6);
    assertEquals(0.01f, ControlsMath.brightness(0.2f, -5f), 1e-6);
    assertEquals(1f, ControlsMath.brightness(0.9f, 0.5f), 1e-6);
    assertEquals(0.7f, ControlsMath.brightness(0.5f, 0.2f), 1e-6);
}
@Test public void volumeMath() {
    assertEquals(0, ControlsMath.volume(0, 15, -0.5f));
    assertEquals(15, ControlsMath.volume(15, 15, 0.3f));
    assertEquals(9, ControlsMath.volume(6, 15, 0.2f));
    assertEquals(0, ControlsMath.volume(3, 0, 0.5f));
    assertEquals(0f, ControlsMath.volumeLevel(5, 0), 0f);
    assertEquals(0.6f, ControlsMath.volumeLevel(9, 15), 1e-6);
}
@Test public void slotsAndFeatures() {
    PlayerControlsModule m = new PlayerControlsModule();
    assertEquals("brightness", m.playerDragFeature(NexModulePlayerControls.SIDE_LEFT));
    assertEquals("volume", m.playerDragFeature(NexModulePlayerControls.SIDE_RIGHT));
    List<NexModulePlayerControls.ToolButton> b = m.playerToolButtons();
    assertEquals(1, b.size());
    assertEquals("lock", b.get(0).id);
    assertEquals("lock", b.get(0).featureId);
    assertEquals(NexModulePlayerControls.TOOL_LOCK, b.get(0).replaces);
    assertNull(b.get(0).iconAsset);
}
@Test public void importsOnlyContract() throws Exception {
    // read both .java files under modules-src/playercontrols; every
    // "import neel.nex.player." line must start with
    // "import neel.nex.player.modules.host." (same pattern as ThemesGuardTest)
}
```

- [ ] **Step 2: Run, expect FAIL** — `./gradlew testDebugUnitTest --tests "neel.nex.player.modules.playercontrols.*"`: classes missing.

- [ ] **Step 3: Implement `ControlsMath`** per the Interfaces block.

- [ ] **Step 4: Implement `PlayerControlsModule`.** `onLoad` stores the host. `onPlayerDrag`: on `PHASE_START` capture the start value (left: `host.playerBrightness(player)`; right: current `STREAM_MUSIC` volume and max); on every phase apply via `ControlsMath` → `playerSetBrightness` / `setStreamVolume(STREAM_MUSIC, v, 0)` and call `playerShowLevel(player, LEVEL_BRIGHTNESS|LEVEL_VOLUME, level)`. `onToolButton("lock")` → `playerSetInputLocked(player, true)`. `createScreen`: palette-coloured scroll view with title "Player Controls" and three short lines explaining the switches (wording is the builder's). Other `NexModule` methods: no-ops (`onRemove` → `{0,0}`, `itemMenuLabel` → null).

- [ ] **Step 5: Run the module tests, expect PASS;** then the full suite: `./gradlew testDebugUnitTest` → only the 3 known Neel-side failures (SubtitleModuleGuardTest, SmbProtocolTest.traversalAndAdsRefused, SmbServerGuardTest.packScriptAndArtwork).

- [ ] **Step 6: Commit** — module sources, guard test, `app/build.gradle`; message "Player Controls module: brightness, volume and lock (source + tests)".

### Task 3: Pack, sign and hand over for the device test

**Files:**
- Create: `tools/pack-playercontrols-nx.sh`
- Create: `modules-src/playercontrols/make_art.py` (stdlib PNG writer, like `modules-src/hookprobe/make_icons.py`) producing `icon.png` (square) and `banner.png` (wide) on the module accent; artwork design is the builder's call
- Modify: `docs/VAPT.md` (A7 row: player-controls module = `player-controls` permission, window brightness, media volume, input lock; no network, no storage)
- Modify (uncommitted): `MODULES_PLAN.md` Wave B status

**Interfaces:**
- Consumes: Task 2 classes; Kit `../NexplayerModuleDevelopmentKit/nxpack` (`sign <dir> --key <pem> --out <nx> --v2`, `validate <nx>`).
- Produces: `../nx-test-kit/4-player-controls/player-controls-1.0.0.nx`

- [ ] **Step 1: Write the pack script** — same shape as `tools/pack-hookprobe-nx.sh` (contract compile incl. `NexModule*.java`, d8 via `d8.bat` on Windows, `nxpack sign --v2` then `nxpack validate`), manifest per Global Constraints, `"accent"` builder's choice, key `../module-keys/vault-signing-private.pem`; fail with a clear message if the key is missing.

- [ ] **Step 2: Run it** — expect `OK neel.nex.playercontrols 1.0.0 (signed .nx, contract v1)` and a fingerprint starting `029233af` (matches the official key).

- [ ] **Step 3: Rebuild APKs** — `./gradlew assembleRelease assembleVapt`; `aapt dump badging` shows `versionCode='77' versionName='5.1.0'`.

- [ ] **Step 4: Commit** — pack script, `make_art.py`, `docs/VAPT.md`; message "Player Controls module: pack script (official key, signature v2)". Do not commit the .nx.

- [ ] **Step 5: Device checklist for the user** — install new vapt APK, then the module:
  - Without the module (or Modules off): no lock button on the player; other tools unchanged.
  - With it: lock in the usual spot with the usual icon; locks; tap shows/hides unlock icon; unlock works.
  - Left swipe: brightness bar + real brightness; right swipe: volume bar + real volume; brightness resets after closing the player.
  - Each switch off removes only its feature (lock off → no lock button).
  - Hook Probe uninstalled first (its lock would claim the same spot; first module wins).
