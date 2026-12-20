# A-B Repeat Module Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Official `neel.nex.abrepeat` module: an exact A-B loop on the player's tool row that survives seeks inside the loop, plus optional frame-step buttons.

**Architecture:** Pure loop rules in `AbLoop` (tested on the JVM). `AbRepeatModule` wires them to the 5.2 host: `NexModulePlayerControls` buttons, `PlayerEvents` and `PlayerScreenEvents`, `playerNotifyAt` for B, `playerSeek` back to A, and `playerStepFrame`. It is tested with a `java.lang.reflect.Proxy` fake of `ModuleHost`. It is packed like Skip Intro.

**Tech Stack:** Android Java (module compiled against the host contract only), JUnit 4, Python stdlib art script, `nxpack` from the Kit.

**Spec:** `docs/superpowers/specs/2026-12-20-ab-repeat-module-design.md`

## Global Constraints

- Branch `feature`. No Claude co-author line. Don't push.
- Module id `neel.nex.abrepeat`, name "A-B Repeat", version `1.0.0`, versionCode 1, contract 1, `"minHost": 78`, `"signing": 2`, permissions `["player-events", "player-controls"]`, accent `#E0703A`.
- Features: `{"id":"loop","name":"A-B loop","default":true}` and `{"id":"frame-step","name":"Frame step buttons","default":false}`.
- Tool buttons, in this order: `ab` (label "A-B repeat", icon `ab.png`, feature `loop`), `prev` ("Previous frame", `prev_frame.png`, `frame-step`), `next` ("Next frame", `next_frame.png`, `frame-step`). None replaces a host button.
- Numbers: B at least **500 ms** after A. Past-B safety net when position > B + **300 ms**.
- Chip copy, exact (each ≤ 40 characters): `"A " + t`, `"Loop " + tA + "–" + tB` (en dash), `"B must be after A"`, `"Loop off"`, `"Can't step here"`.
- Time text: `m:ss.d`; from one hour on, `h:mm:ss.d` (tenths are rounded down).
- Module code imports only `neel.nex.player.modules.host.*` from NexPlayer. Each source file is under 599 lines.
- Signing key `../module-keys/vault-signing-private.pem`. Output `../nx-test-kit/9-ab-repeat/ab-repeat-1.0.0.nx`.
- Test command `./gradlew :app:testDebugUnitTest`. Two failures are known and not ours: `SmbProtocolTest.traversalAndAdsRefused` and `SmbServerGuardTest.packScriptAndArtwork`.

## Review Focus

1. **+10 lands past B while looping**: the next position event goes back to A and the loop continues. Test in Task 2 (`pastBReturnsToA`).
2. **A seek inside A–B**: the module does nothing. The host alarm stays armed and fires at B. Test in Task 2 (`seekInsideLoopKeepsAlarm`): a position inside the range causes no seek or re-arm.
3. **Clear, then a late alarm or position event**: no seek happens after "Loop off". Test in Task 2 (`noSeekAfterClear`).
4. **A new file while looping**: the loop resets, and the old A and B are never used on the new file. Test in Task 2 (`newFileResetsLoop`).
5. **Tapping B before A, or under 500 ms after A**: chip "B must be after A", A is kept, and no loop starts. Test in Task 1 (`bTooEarlyKeepsA`).

---

### Task 1: Loop rules (`AbLoop`)

**Files:**
- Create: `modules-src/abrepeat/java/neel/nex/player/modules/abrepeat/AbLoop.java`
- Modify: `app/build.gradle` (add `'../modules-src/abrepeat/java'` to the test source list next to `skipintro`, line ~29)
- Test: `app/src/test/java/neel/nex/player/modules/abrepeat/AbLoopTest.java`

**Interfaces:**
- Produces: `final class AbLoop` (package-private), with:
  - `static final long MIN_LEN_MS = 500, PAST_B_SLACK_MS = 300;`
  - `enum Tap { SET_A, SET_B, B_TOO_EARLY, CLEARED }`
  - `Tap tap(long posMs)`: no A → SET_A; A set and no B → SET_B if `pos >= a + 500`, else B_TOO_EARLY (state unchanged); looping → CLEARED (both reset).
  - `boolean looping()`, `long a()`, `long b()` (−1 when unset), `void reset()`
  - `boolean pastB(long posMs)`: `looping() && posMs > b + 300`
  - `static String time(long ms)`

- [ ] **Step 1: Write failing tests** in `AbLoopTest`:
  - `tapCycle`: `tap(1000)` → SET_A, `a()==1000`, not looping; `tap(3000)` → SET_B, looping, `b()==3000`; `tap(5000)` → CLEARED, `a()==-1`, `b()==-1`, not looping.
  - `bTooEarlyKeepsA`: `tap(1000)`; `tap(1400)` → B_TOO_EARLY, `a()==1000`, not looping; `tap(500)` → B_TOO_EARLY; `tap(1500)` → SET_B.
  - `pastBRule`: A=1000, B=3000; `pastB(3300)` false, `pastB(3301)` true, `pastB(2000)` false; after `reset()`, `pastB(9000)` false.
  - `timeText`: `time(0)`="0:00.0", `time(83_456)`="1:23.4", `time(3_723_900)`="1:02:03.9", `time(-5)`="0:00.0".
- [ ] **Step 2: Run** `./gradlew :app:testDebugUnitTest --tests "neel.nex.player.modules.abrepeat.AbLoopTest"` → FAIL (class missing).
- [ ] **Step 3: Implement** `AbLoop`, and add the source dir in `app/build.gradle`.
- [ ] **Step 4: Run** the test class → PASS.
- [ ] **Step 5: Commit**: `git add app/build.gradle modules-src/abrepeat app/src/test/java/neel/nex/player/modules/abrepeat/AbLoopTest.java && git commit -m "A-B Repeat module: loop rules and time text (+tests)"`

---

### Task 2: Module entry (`AbRepeatModule`)

**Files:**
- Create: `modules-src/abrepeat/java/neel/nex/player/modules/abrepeat/AbRepeatModule.java`
- Test: `app/src/test/java/neel/nex/player/modules/abrepeat/AbRepeatModuleTest.java`, `.../AbRepeatGuardTest.java`

**Interfaces:**
- Consumes: `AbLoop` (Task 1); `ModuleHost.playerNotifyAt`, `playerSeek`, `playerPosition`, `playerShowChip`, `playerStepFrame`, `registerPlayerEvents` (host 5.2).
- Produces: `public final class AbRepeatModule implements NexModulePlayerControls, ModuleHost.PlayerEvents, ModuleHost.PlayerScreenEvents`.
  - `static final String F_LOOP = "loop", F_FRAME = "frame-step", B_AB = "ab", B_PREV = "prev", B_NEXT = "next";`
  - `onLoad` calls `registerPlayerEvents(this)`.
  - `onPlayerScreenStart` keeps the player in a `WeakReference<Activity>`.
- Behaviour:
  - **`ab` tap:** `loop.tap(host.playerPosition(p))`.
    - SET_A: chip `"A " + time(a)`.
    - SET_B: chip with the loop text, then `playerSeek(p, a)` and `playerNotifyAt(p, b, alarm)`.
    - B_TOO_EARLY: chip "B must be after A".
    - CLEARED: `playerNotifyAt(p, 0, null)` and chip "Loop off".
  - **The alarm** (one field, `ModuleHost.PositionAlarm`): if `loop.looping()`, `playerSeek(player, a)` then `playerNotifyAt(player, b, alarm)`. Otherwise do nothing.
  - **`onPosition(pos)`:** if `loop.pastB(pos)` and the player is non-null, seek to A and re-arm, the same as the alarm.
  - **`onStart` / `onStop`:** `loop.reset()`.
  - **`prev` / `next`:** `playerStepFrame(p, -1 / +1)`; on -1, chip "Can't step here".
  - **Drags, item menu, removal hooks:** `playerDragFeature` → null, `itemMenuLabel` → null, `removalPrompt` → null, `onRemove` → `{0,0}`.
  - **Module screen:** `createScreen` returns a short how-to in Player Controls' style (title "A-B Repeat", three lines: how to set A and B, that seeks inside the loop keep it, that frame-step buttons are switched on in Modules).

- [ ] **Step 1: Write failing tests.**
  - In `AbRepeatModuleTest`, build a `ModuleHost` with `java.lang.reflect.Proxy` that records `method name + args` into a list, returns `position` (a test field) for `playerPosition`, `true` for booleans, `-1L` for `playerStepFrame`, and null otherwise. Call `onLoad(fake)`, then `onPlayerScreenStart(null, "/v/a.mkv", "a")`. Tests:
    - `setAThenBStartsLoop`: position 1000, tap `ab`; position 3000, tap `ab` → the calls include `playerSeek(1000)` and `playerNotifyAt(3000, <non-null>)`. Chips seen: "A 0:01.0", then "Loop 0:01.0–0:03.0".
    - `alarmLoopsBack`: after the above, invoke the captured alarm's `onReached(null, 3000)` → another `playerSeek(1000)` and `playerNotifyAt(3000, same alarm)`.
    - `pastBReturnsToA`: looping 1000–3000; `onPosition(3400)` → `playerSeek(1000)` and a re-arm at 3000.
    - `seekInsideLoopKeepsAlarm`: looping; clear the record; `onPosition(2000)` → no `playerSeek` and no `playerNotifyAt`.
    - `noSeekAfterClear`: looping; tap `ab` → `playerNotifyAt(0, null)` and chip "Loop off"; clear the record; invoke the old alarm and `onPosition(5000)` → no `playerSeek`.
    - `newFileResetsLoop`: looping; `onStart("/v/b.mkv", "b", 60000)`; `onPosition(5000)` → no seek; the next `ab` tap gives chip "A …" (a fresh A).
    - `frameButtons`: tap `next` → `playerStepFrame(+1)`; it returns -1, so chip "Can't step here". Tap `prev` → `playerStepFrame(-1)`.
  - In `AbRepeatGuardTest`, modelled on `SkipIntroGuardTest`:
    - `buttons`: three buttons with ids, features and icons as in Global Constraints, `replaces` null; drag features null.
    - `importsOnlyContract`.
    - `chipTextsFit`: every literal is ≤ 40 characters and at least 3 are found.
    - `filesUnderChunkLimit`.
- [ ] **Step 2: Run** `--tests "neel.nex.player.modules.abrepeat.*"` → FAIL (`AbRepeatModule` missing).
- [ ] **Step 3: Implement** `AbRepeatModule`.
- [ ] **Step 4: Run** the abrepeat tests → PASS. Then run the full suite → only the 2 known failures.
- [ ] **Step 5: Commit**: `git add modules-src/abrepeat app/src/test/java/neel/nex/player/modules/abrepeat && git commit -m "A-B Repeat module: entry, loop on the position alarm, seeks inside A-B, frame step"`

---

### Task 3: Artwork, pack script, signed .nx

**Files:**
- Create: `modules-src/abrepeat/make_art.py` (stdlib only, like Skip Intro's). It writes:
  - `icon.png` 192×192 and `banner.png` 960×360: white "A⟲B" glyph shapes on the accent `#E0703A`;
  - `assets/ab.png`, `assets/prev_frame.png`, `assets/next_frame.png`: 48×48, white on transparent. `prev_frame` is a bar plus a left triangle; `next_frame` is a right triangle plus a bar.
- Create: `tools/pack-abrepeat-nx.sh`, a copy of `pack-skipintro-nx.sh` with the module dir, the output dir `9-ab-repeat`, the file name `ab-repeat-1.0.0.nx`, and the manifest from Global Constraints (description: "Loop part of a video exactly: set A and B on the player. Seeks inside the loop keep it. Optional frame-step buttons.").
- Test: extend `AbRepeatGuardTest` with `packScriptAndArtwork`: the script contains `"minHost": 78`, `neel.nex.abrepeat`, `--v2` and both feature ids; `make_art.py` writes the three asset names.

- [ ] **Step 1: Write** the failing `packScriptAndArtwork` test; run it → FAIL (files missing).
- [ ] **Step 2: Create** `make_art.py` and the pack script; run the test → PASS.
- [ ] **Step 3: Pack:**

  ```
  JAVAC="/c/Program Files/Java/jdk-17/bin/javac" TMPDIR=<scratchpad>/packtmp bash tools/pack-abrepeat-nx.sh
  ```

  Expected: `nxpack validate` passes, and the script prints the size and sha256 of `../nx-test-kit/9-ab-repeat/ab-repeat-1.0.0.nx`.
- [ ] **Step 4: Run** the full suite → only the 2 known failures.
- [ ] **Step 5: Commit**: `git add modules-src/abrepeat/make_art.py tools/pack-abrepeat-nx.sh app/src/test/java/neel/nex/player/modules/abrepeat/AbRepeatGuardTest.java && git commit -m "A-B Repeat module: artwork, pack script (official key, signature v2, minHost 78)"`
- [ ] **Step 6: Hand to the user for the phone test.** Copy the `.nx` to the phone (with `MSYS_NO_PATHCONV=1`; on the Xiaomi, check that the name still ends in `.nx`). Then send the user a numbered checklist covering:
  - setting A and B, and checking that the loop is exact;
  - ±10 and dragging inside the loop;
  - +10 past B;
  - Loop off;
  - a new file;
  - frame step on and off;
  - a loop over SMB.
