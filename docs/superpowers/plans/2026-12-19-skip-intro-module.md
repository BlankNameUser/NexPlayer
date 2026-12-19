# Skip Intro Module Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** An official `.nx` module `neel.nex.skipintro` that lets the user mark a show's intro and credits once per folder and then skips them automatically in every episode of that folder.

**Architecture:** Pure logic (`SkipMarks` data + JSON + time/folder helpers, `SkipRule` per-playback state machine) is JVM-tested. The module entry wires the 5.1 contract: one player tool button opens `MarkDialog`; `PlayerEvents.onPosition` feeds `SkipRule`, which tells the module when to `playerSeek` + `playerShowChip`. `SkipStore` keeps one JSON per folder in module-private SharedPreferences. `SkipScreen` (styled by `SkipUi`, a copy of the Updates module's `UpdatesUi`) lists and edits saved folders.

**Tech Stack:** Java 8 source level, Android API (min 24), host contract `neel.nex.player.modules.host.*` (5.1, contract v1), JUnit 4 + `org.json` (test), bash pack script with `nxpack` from ../NexplayerModuleDevelopmentKit.

**Spec:** `docs/superpowers/specs/2026-12-19-skip-intro-module-design.md`

## Global Constraints

- Module id `neel.nex.skipintro`, name "Skip Intro", version `1.0.0`, versionCode 1, `"contract": 1`, `"minHost": 77`, `"signing": 2`, author "NexPlayer", entry `neel.nex.player.modules.skipintro.SkipIntroModule`.
- **No host change.** Nothing under `app/src/main` changes. Use only the released 5.1 contract.
- Permissions exactly `["player-events", "player-controls"]`.
- Features: `{"id":"intro","name":"Skip intro","default":true}`, `{"id":"credits","name":"Skip credits","default":true}`.
- Module code imports only `neel.nex.player.modules.host.*` from the app (guard test enforces it).
- Times in ms; `-1` = unset. Natural-play window `pos - prev <= 2500`; intro skip only while `pos < end - 2000`; credits skip only while `pos < duration - 2000`, seek target `duration - 500`; a saved intro needs `end >= start + 5000`.
- Chips go through `host.playerShowChip`, which cuts text at 40 characters: every chip string ≤ 40 chars.
- Every Java file under 599 lines. Commits carry no attribution lines.
- Pack with JDK 17 javac: `JAVAC="/c/Program Files/Java/jdk-17/bin/javac" TMPDIR=<a C:/ temp dir> bash tools/pack-skipintro-nx.sh`. Output `../nx-test-kit/8-skip-intro/skip-intro-1.0.0.nx`, signed with the official key `../module-keys/vault-signing-private.pem`, v2.

## Review Focus

1. **User seeks backward and re-watches into the intro** → no second skip in the same playback (once per playback). Test: `SkipRuleTest.noSecondIntroSkipAfterSeekBack` in Task 1.
2. **File resumed from history inside the intro** (first position already past `start`) → no skip. Test: `SkipRuleTest.resumeInsideIntroDoesNotSkip` in Task 1.
3. **SMB and local URIs, URIs with no folder** (`smb://host/share/Show/ep.mkv`, `/storage/emulated/0/Show/ep.mkv`, `content://x/42`, `ep.mkv`) → correct folder, empty folder means marking is refused with a chip. Test: `SkipMarksTest.folderOfVariants` in Task 1.
4. **Corrupt or old JSON in prefs** (missing fields, not JSON) → treated as "no marks", never a crash. Test: `SkipMarksTest.badJsonIsNull` in Task 1.
5. **Credits marker at or after the file's end, or duration unknown (0)** → no credits skip, no seek past the end. Test: `SkipRuleTest.creditsNeedRoomBeforeEnd` in Task 1.

---

### Task 1: Core logic — marks, folder key, time text, skip rule

**Files:**
- Create: `modules-src/skipintro/java/neel/nex/player/modules/skipintro/SkipMarks.java`
- Create: `modules-src/skipintro/java/neel/nex/player/modules/skipintro/SkipRule.java`
- Modify: `app/build.gradle` (test `java.srcDirs` list: add `'../modules-src/skipintro/java'` after the updates entry)
- Test: `app/src/test/java/neel/nex/player/modules/skipintro/SkipMarksTest.java`
- Test: `app/src/test/java/neel/nex/player/modules/skipintro/SkipRuleTest.java`

**Interfaces:**
- Produces:
  - `final class SkipMarks` (package-private) with public-in-package mutable fields `String name, folder; long startMs = -1, endMs = -1, creditsMs = -1; boolean auto = true;`
  - `static String folderOf(String uri)` — strip `?`/`#` part, strip one trailing `/`; return everything before the last `/`; return `""` when there is no `/`, or when the only `/` characters are the `://` of the scheme (e.g. `content://x` → `""`, but `content://x/42` → `content://x`).
  - `static String displayName(String folder)` — last path segment, URL-decoded (`+` kept as `+`), `""` → `"Unknown folder"`.
  - `static String key(String folder)` — lowercase hex SHA-256 of the UTF-8 folder string.
  - `boolean introReady()` — `startMs >= 0 && endMs >= startMs + 5000`.
  - `boolean creditsReady()` — `creditsMs >= 0`.
  - `boolean isEmpty()` — no marker set.
  - `String toJson()` / `static SkipMarks fromJson(String s)` — keys `name, folder, start, end, credits, auto`; `fromJson` returns `null` for null/blank/non-JSON/missing `folder`.
  - `static String formatTime(long ms)` — `m:ss` under one hour, `h:mm:ss` from one hour; `ms < 0` → `"—"`.
  - `static long parseTime(String s)` — accepts `ss`, `m:ss`, `h:mm:ss` (trimmed); seconds and minutes parts after a colon must be `< 60`; blank or invalid → `-1`.
  - `String summary()` — e.g. `"Intro 1:05–2:35 · Credits 21:40"`; parts that aren't set are left out; nothing set → `"No times saved"`.
  - `final class SkipRule` with `void reset()`, and `long onPosition(long posMs, SkipMarks m, long durationMs, boolean introOn, boolean creditsOn)` returning the seek target in ms, or `-1` for no skip; plus `int lastKind()` returning `KIND_INTRO = 1` or `KIND_CREDITS = 2` for the last non-`-1` result. Constants `NATURAL_MS = 2500`, `INTRO_TAIL_MS = 2000`, `CREDITS_TAIL_MS = 2000`, `CREDITS_TARGET_BEFORE_END_MS = 500`.

- [ ] **Step 1: Write the failing tests**

`SkipMarksTest`:
```java
@Test public void folderOfVariants() {
    assertEquals("smb://host/share/Show S01", SkipMarks.folderOf("smb://host/share/Show S01/ep1.mkv"));
    assertEquals("/storage/emulated/0/Show", SkipMarks.folderOf("/storage/emulated/0/Show/ep.mkv"));
    assertEquals("smb://host/share/Show", SkipMarks.folderOf("smb://host/share/Show/ep.mkv?x=1#t"));
    assertEquals("content://x", SkipMarks.folderOf("content://x/42"));
    assertEquals("", SkipMarks.folderOf("content://x"));
    assertEquals("", SkipMarks.folderOf("ep.mkv"));
    assertEquals("", SkipMarks.folderOf(null));
}
@Test public void displayNameDecodes() {
    assertEquals("Show S01", SkipMarks.displayName("smb://h/s/Show%20S01"));
    assertEquals("A+B", SkipMarks.displayName("/x/A+B"));
    assertEquals("Unknown folder", SkipMarks.displayName(""));
}
@Test public void keyIsStableHex() {
    String k = SkipMarks.key("smb://h/s/Show");
    assertEquals(64, k.length());
    assertEquals(k, SkipMarks.key("smb://h/s/Show"));
    assertNotEquals(k, SkipMarks.key("smb://h/s/show"));
}
@Test public void jsonRoundTrip() {
    SkipMarks m = new SkipMarks(); m.folder = "smb://h/s/Show"; m.name = "Show";
    m.startMs = 65000; m.endMs = 155000; m.creditsMs = 1300000; m.auto = false;
    SkipMarks r = SkipMarks.fromJson(m.toJson());
    assertEquals(65000, r.startMs); assertEquals(155000, r.endMs);
    assertEquals(1300000, r.creditsMs); assertFalse(r.auto); assertEquals("Show", r.name);
}
@Test public void badJsonIsNull() {
    assertNull(SkipMarks.fromJson(null)); assertNull(SkipMarks.fromJson(""));
    assertNull(SkipMarks.fromJson("not json")); assertNull(SkipMarks.fromJson("{\"start\":5}"));
    SkipMarks r = SkipMarks.fromJson("{\"folder\":\"/x\"}");
    assertEquals(-1, r.startMs); assertTrue(r.auto); assertTrue(r.isEmpty());
}
@Test public void timeText() {
    assertEquals("1:05", SkipMarks.formatTime(65000));
    assertEquals("0:00", SkipMarks.formatTime(0));
    assertEquals("1:02:03", SkipMarks.formatTime(3723000));
    assertEquals("—", SkipMarks.formatTime(-1));
    assertEquals(65000, SkipMarks.parseTime(" 1:05 "));
    assertEquals(45000, SkipMarks.parseTime("45"));
    assertEquals(3723000, SkipMarks.parseTime("1:02:03"));
    assertEquals(-1, SkipMarks.parseTime("1:75"));
    assertEquals(-1, SkipMarks.parseTime(""));
    assertEquals(-1, SkipMarks.parseTime("abc"));
}
@Test public void readinessAndSummary() {
    SkipMarks m = new SkipMarks(); m.startMs = 65000; m.endMs = 69000;
    assertFalse(m.introReady());          // under 5 s
    m.endMs = 155000; assertTrue(m.introReady());
    assertEquals("Intro 1:05–2:35", m.summary());
    m.creditsMs = 1300000; assertEquals("Intro 1:05–2:35 · Credits 21:40", m.summary());
    assertEquals("No times saved", new SkipMarks().summary());
}
```

`SkipRuleTest` (helper `marks(65000, 155000, 1300000)` builds a `SkipMarks` with `auto = true`; duration `1400000`):
```java
@Test public void naturalPlaySkipsIntroOnce() {
    SkipRule r = new SkipRule();
    assertEquals(-1, r.onPosition(64000, m, D, true, true));
    assertEquals(155000, r.onPosition(65000, m, D, true, true));
    assertEquals(SkipRule.KIND_INTRO, r.lastKind());
}
@Test public void seekIntoIntroDoesNotSkip() {
    SkipRule r = new SkipRule();
    r.onPosition(10000, m, D, true, true);
    assertEquals(-1, r.onPosition(80000, m, D, true, true));
}
@Test public void noSecondIntroSkipAfterSeekBack() {
    SkipRule r = new SkipRule();
    r.onPosition(64000, m, D, true, true);
    r.onPosition(65000, m, D, true, true);          // skipped
    r.onPosition(10000, m, D, true, true);          // user seeks back
    r.onPosition(64000, m, D, true, true);
    assertEquals(-1, r.onPosition(65500, m, D, true, true));
}
@Test public void resumeInsideIntroDoesNotSkip() {
    SkipRule r = new SkipRule();
    assertEquals(-1, r.onPosition(70000, m, D, true, true));
    assertEquals(-1, r.onPosition(71000, m, D, true, true));
}
@Test public void creditsSkipToNearEnd() {
    SkipRule r = new SkipRule();
    r.onPosition(1299500, m, D, true, true);
    assertEquals(D - 500, r.onPosition(1300400, m, D, true, true));
    assertEquals(SkipRule.KIND_CREDITS, r.lastKind());
}
@Test public void creditsNeedRoomBeforeEnd() {
    SkipRule r = new SkipRule();
    SkipMarks late = marks(65000, 155000, D - 1000);
    r.onPosition(D - 1500, late, D, true, true);
    assertEquals(-1, r.onPosition(D - 900, late, D, true, true));
    SkipRule r2 = new SkipRule();
    r2.onPosition(1299500, m, 0, true, true);
    assertEquals(-1, r2.onPosition(1300400, m, 0, true, true));   // duration unknown
}
@Test public void switchesAndHalfMarks() {
    SkipRule r = new SkipRule();
    r.onPosition(64000, m, D, false, true);
    assertEquals(-1, r.onPosition(65000, m, D, false, true));     // intro feature off
    SkipMarks half = marks(65000, -1, -1);
    SkipRule r2 = new SkipRule();
    r2.onPosition(64000, half, D, true, true);
    assertEquals(-1, r2.onPosition(65000, half, D, true, true));
    SkipMarks off = marks(65000, 155000, -1); off.auto = false;
    SkipRule r3 = new SkipRule();
    r3.onPosition(64000, off, D, true, true);
    assertEquals(-1, r3.onPosition(65000, off, D, true, true));
}
@Test public void resetStartsNewPlayback() {
    SkipRule r = new SkipRule();
    r.onPosition(64000, m, D, true, true); r.onPosition(65000, m, D, true, true);
    r.reset();
    r.onPosition(64000, m, D, true, true);
    assertEquals(155000, r.onPosition(65000, m, D, true, true));
}
```

- [ ] **Step 2: Run tests to verify they fail**

Run: `./gradlew.bat testDebugUnitTest --tests "neel.nex.player.modules.skipintro.*" -q`
Expected: compilation failure, `SkipMarks` / `SkipRule` not found.

- [ ] **Step 3: Implement `SkipMarks` and `SkipRule`**

`SkipRule.onPosition` algorithm (the tests don't fully pin the order):
```java
long prev = this.prev; this.prev = posMs;
if (m == null || !m.auto || prev < 0) return -1;
boolean natural = posMs >= prev && posMs - prev <= NATURAL_MS;
if (!natural) return -1;
if (introOn && !introDone && m.introReady()
        && prev < m.startMs && posMs >= m.startMs && posMs < m.endMs - INTRO_TAIL_MS) {
    introDone = true; kind = KIND_INTRO; return m.endMs;
}
if (creditsOn && !creditsDone && m.creditsReady() && durationMs > 0
        && prev < m.creditsMs && posMs >= m.creditsMs && posMs < durationMs - CREDITS_TAIL_MS) {
    creditsDone = true; kind = KIND_CREDITS; return durationMs - CREDITS_TARGET_BEFORE_END_MS;
}
return -1;
```
`reset()` sets `prev = -1`, both done flags false. `SkipMarks.toJson` / `fromJson` use `org.json`. `key` uses `java.security.MessageDigest`. `displayName` uses `java.net.URLDecoder` after replacing `+` with `%2B`, catching any exception and returning the raw segment.

- [ ] **Step 4: Run tests to verify they pass**

Run: `./gradlew.bat testDebugUnitTest --tests "neel.nex.player.modules.skipintro.*" -q`
Expected: exit 0, no output.

- [ ] **Step 5: Commit**

```bash
git add -- modules-src/skipintro app/build.gradle app/src/test/java/neel/nex/player/modules/skipintro
git commit -m "Skip Intro module: marks, folder key, time text, skip rule (+tests)" -- modules-src/skipintro app/build.gradle app/src/test/java/neel/nex/player/modules/skipintro
```

---

### Task 2: Module entry, store and the player mark dialog

**Files:**
- Create: `modules-src/skipintro/java/neel/nex/player/modules/skipintro/SkipStore.java`
- Create: `modules-src/skipintro/java/neel/nex/player/modules/skipintro/SkipIntroModule.java`
- Create: `modules-src/skipintro/java/neel/nex/player/modules/skipintro/MarkDialog.java`
- Test: `app/src/test/java/neel/nex/player/modules/skipintro/SkipIntroGuardTest.java`

**Interfaces:**
- Consumes: `SkipMarks`, `SkipRule` (Task 1).
- Produces:
  - `final class SkipStore` — `SkipStore(Context c)` over SharedPreferences `"nexplayer_skipintro"` (MODE_PRIVATE), one string per `SkipMarks.key(folder)`. Methods: `SkipMarks get(String folder)` (null when none or bad JSON), `void put(SkipMarks m)` (removes the entry when `m.isEmpty()`), `void remove(String folder)`, `List<SkipMarks> all()` (sorted by `name`, case-insensitive), `int count()`, `void wipe()`.
  - `public final class SkipIntroModule implements NexModulePlayerControls, NexModuleSettings, ModuleHost.PlayerEvents, ModuleHost.PlayerScreenEvents`, constants `F_INTRO = "intro"`, `F_CREDITS = "credits"`, `BUTTON_ID = "mark"`, `ICON = "skip.png"`.
  - `static void MarkDialog.show(Activity player, ModuleHost host, SkipStore store, String folder, long posMs, Runnable onSaved)` — `onSaved` runs after every change to the store.

Behaviour of `SkipIntroModule`:
- `onLoad`: keep `host`, `host.registerPlayerEvents(this)`.
- `playerToolButtons()`: exactly one `new ToolButton(BUTTON_ID, "Skip intro", ICON, F_INTRO)` (replaces nothing; the button follows the `intro` switch — builder's call, noted in the spec's "left to the builder").
- `playerDragFeature(side)`: `null` for both sides; `onPlayerDrag`: no-op.
- `onStart(uri, title, durationMs)`: remember `folder = SkipMarks.folderOf(uri)`, `duration`, `rule.reset()`, and load `marks` from the store (lazily created on the first player Activity; `onStart` has no Context, so load in `onPlayerScreenStart` and also re-read after `MarkDialog` saves).
- `onPlayerScreenStart(player, uri, title)`: keep a `WeakReference<Activity>` to the player, create the store if null, load `marks` for `folder`.
- `onPosition(pos)`: if the player ref is gone, return. `long t = rule.onPosition(pos, marks, duration, host.featureEnabled(p, F_INTRO), host.featureEnabled(p, F_CREDITS))`; when `t >= 0`: `host.playerSeek(p, t)` and chip `"Intro skipped"` or `"Credits skipped"` by `rule.lastKind()`.
- `onStop`: clear player ref, `marks = null`, `rule.reset()`.
- `onToolButton(player, id)`: `pos = host.playerPosition(player)`; if `folder` is empty → chip `"This file has no folder to save to"`; else `MarkDialog.show(player, host, store, folder, pos, () -> marks = store.get(folder))`.
- `itemMenuLabel()` → null. `createScreen` → `SkipScreen.create(activity, host, store)` (Task 3; until Task 3 lands, return a plain `TextView` and leave a `// Task 3` note). `createSettings` → `SkipSettingsView.create(...)` (Task 3; same placeholder rule).
- `removalPrompt(a)`: `"Skip times for N folder(s) will be deleted."` (N = `store.count()`, singular "folder" when 1). `onRemove`: `store.wipe()`, return `{1, 0}`. `lock()`: no-op. `onBackPressed` → false; screen resume/pause and `onActivityResult`: no-op.

`MarkDialog` (AlertDialog on the player, themed by the system dialog):
- Title: `"At " + formatTime(posMs) + " · " + displayName(folder)`.
- Items (each shows the saved value when set, e.g. `"Intro starts here (saved 1:05)"`): Intro starts here / Intro ends here / Credits start here / Clear this folder. Negative button "Close".
- Intro start: set `startMs = posMs`; if an existing end is now `< start + 5000`, unset it. Chip `"Intro start " + formatTime(pos)`.
- Intro end: if start unset → chip `"Mark where the intro starts first"`; if `pos < start + 5000` → chip `"Intro end must be after the start"`; else save and chip `"Intro " + formatTime(start) + "–" + formatTime(pos) + " saved"` (≤ 40 chars even with h:mm:ss times).
- Credits: save `creditsMs = posMs`, chip `"Credits start " + formatTime(pos)`.
- Clear: `store.remove(folder)`, chip `"Skip times cleared"`.
- Every save sets `name = displayName(folder)`, `folder`, keeps `auto`, calls `store.put`, then `onSaved.run()`.

- [ ] **Step 1: Write the failing guard test**

```java
@Test public void toolButtonAndNoDrags() {
    SkipIntroModule m = new SkipIntroModule();
    List<NexModulePlayerControls.ToolButton> b = m.playerToolButtons();
    assertEquals(1, b.size());
    assertEquals("mark", b.get(0).id);
    assertEquals("intro", b.get(0).featureId);
    assertEquals("skip.png", b.get(0).iconAsset);
    assertNull(b.get(0).replaces);
    assertNull(m.playerDragFeature(NexModulePlayerControls.SIDE_LEFT));
    assertNull(m.playerDragFeature(NexModulePlayerControls.SIDE_RIGHT));
    assertNull(m.itemMenuLabel());
}
@Test public void importsOnlyContract() { /* same shape as PlayerControlsGuardTest.importsOnlyContract,
    over every .java file in modules-src/skipintro/java/neel/nex/player/modules/skipintro/ (list the dir) */ }
@Test public void chipTextsFit() { /* read MarkDialog.java and SkipIntroModule.java; every string literal
    passed directly to playerShowChip(...) is <= 40 chars (regex over the source: playerShowChip\([^,]+,\s*"([^"]*)") */ }
```

- [ ] **Step 2: Run it to verify it fails**

Run: `./gradlew.bat testDebugUnitTest --tests "neel.nex.player.modules.skipintro.SkipIntroGuardTest" -q`
Expected: compilation failure, `SkipIntroModule` not found.

- [ ] **Step 3: Implement `SkipStore`, `SkipIntroModule`, `MarkDialog`** as specified above.

- [ ] **Step 4: Run the module tests**

Run: `./gradlew.bat testDebugUnitTest --tests "neel.nex.player.modules.skipintro.*" -q`
Expected: exit 0.

- [ ] **Step 5: Commit**

```bash
git add -- modules-src/skipintro app/src/test/java/neel/nex/player/modules/skipintro
git commit -m "Skip Intro module: entry, store, mark dialog on the player" -- modules-src/skipintro app/src/test/java/neel/nex/player/modules/skipintro
```

---

### Task 3: Module screen and settings page

**Files:**
- Create: `modules-src/skipintro/java/neel/nex/player/modules/skipintro/SkipUi.java` (copy of `modules-src/updates/.../UpdatesUi.java`, package and class name changed, plus a themed `Switch` factory like `SmbScreenViews.themedSwitch`)
- Create: `modules-src/skipintro/java/neel/nex/player/modules/skipintro/SkipScreen.java`
- Create: `modules-src/skipintro/java/neel/nex/player/modules/skipintro/SkipSettingsView.java`
- Modify: `SkipIntroModule.java` (replace the Task 2 placeholders)

**Interfaces:**
- Consumes: `SkipStore`, `SkipMarks`.
- Produces: `static View SkipScreen.create(Activity a, ModuleHost host, SkipStore store)`, `static View SkipSettingsView.create(Activity a, ModuleHost host)`.

Screen content (same layout rules as `UpdatesScreen`: 20dp sides, 24dp top, 136dp bottom clearance, page background `p.background`):
- Header "Skip Intro", sub "Skips the intro and credits you marked".
- Empty state card "How to start": "Play an episode. When the intro starts, tap the Skip intro button on the player and choose Intro starts here. When it ends, tap it again and choose Intro ends here. Every episode in that folder then skips it."
- One card per `store.all()` entry: heading = `name`; body `summary()`; a row "Auto-skip" with a themed switch bound to `auto` (saves immediately); soft buttons **Edit** and **Clear**.
- Edit: AlertDialog with three labelled EditTexts (Intro start, Intro end, Credits start), prefilled with `formatTime` or blank, hint `m:ss`. Save: parse each with `parseTime`; any non-blank field that parses to -1 → keep the dialog open and show the error under it ("Use m:ss, for example 1:05"); intro end set without start, or end `< start + 5000` → error "Intro end must be at least 5 s after the start". Valid → `store.put`, rebuild the screen.
- Clear: confirm dialog "Clear the skip times for <name>?" → `store.remove(folder)`, rebuild.
- Known limit note at the bottom (secondary 12sp): "Shows whose intro starts at a different time in each episode can't be skipped reliably. Turn Auto-skip off for those."

Settings page: one secondary-text paragraph (same text as the empty state plus the known limit); no buttons.

- [ ] **Step 1: Add to `SkipIntroGuardTest`**

```java
@Test public void filesUnderChunkLimit() { /* every .java in the skipintro source dir has < 599 lines */ }
```

- [ ] **Step 2: Implement the three files and wire them in `SkipIntroModule`.**

- [ ] **Step 3: Run the module tests**

Run: `./gradlew.bat testDebugUnitTest --tests "neel.nex.player.modules.skipintro.*" -q`
Expected: exit 0.

- [ ] **Step 4: Commit**

```bash
git add -- modules-src/skipintro app/src/test/java/neel/nex/player/modules/skipintro
git commit -m "Skip Intro module: screen (saved folders, edit, clear) and settings page" -- modules-src/skipintro app/src/test/java/neel/nex/player/modules/skipintro
```

---

### Task 4: Artwork, pack script, docs, packed `.nx`

**Files:**
- Create: `modules-src/skipintro/make_art.py` — stdlib only, like `modules-src/playercontrols/make_art.py` (RGB `icon.png` 192×192 and `banner.png` 960×360 on accent `#7A5CFA`) plus, like `modules-src/hookprobe/make_icons.py`, an RGBA white glyph `assets/skip.png` (same size as Hook Probe's icons): two right-pointing triangles and a bar (⏭).
- Create: `tools/pack-skipintro-nx.sh` — copy of `tools/pack-updates-nx.sh` with `MOD=modules-src/skipintro`, class dir `neel/nex/player/modules/skipintro`, `make_art.py` run into the package dir (it writes `assets/skip.png` itself), output `../nx-test-kit/8-skip-intro/skip-intro-1.0.0.nx`, and this manifest:
  ```json
  {
    "id": "neel.nex.skipintro",
    "name": "Skip Intro",
    "version": "1.0.0",
    "versionCode": 1,
    "contract": 1,
    "minHost": 77,
    "signing": 2,
    "entry": "neel.nex.player.modules.skipintro.SkipIntroModule",
    "author": "NexPlayer",
    "description": "Mark a show's intro and credits once; every episode in that folder skips them. Shows whose intro moves between episodes can't be skipped reliably.",
    "accent": "#7A5CFA",
    "permissions": ["player-events", "player-controls"],
    "features": [
      {"id": "intro", "name": "Skip intro", "default": true},
      {"id": "credits", "name": "Skip credits", "default": true}
    ]
  }
  ```
- Modify: `docs/VAPT.md` — append to the 5.1 contract-additions cell a **19 Dec (Phase 4)** sentence: Skip Intro module (`neel.nex.skipintro`, official key, v2-signed) declares `player-events` and `player-controls`; no network; stores folder URIs (sanitized, no login) and times in `nexplayer_skipintro.xml`; deleting the module wipes it.
- Modify: `MODULES_PLAN.md` is **not** committed (user rule); update its Wave B skip-intro row status locally only.
- Test: add to `SkipIntroGuardTest`.

- [ ] **Step 1: Add the failing pack-script test**

```java
@Test public void packScriptManifest() throws Exception {
    String s = read("tools/pack-skipintro-nx.sh");   // same ../ fallback as the dir lookup
    assertTrue(s.contains("\"id\": \"neel.nex.skipintro\""));
    assertTrue(s.contains("\"minHost\": 77"));
    assertTrue(s.contains("\"signing\": 2"));
    assertTrue(s.contains("[\"player-events\", \"player-controls\"]"));
    assertTrue(s.contains("{\"id\": \"intro\""));
    assertTrue(s.contains("{\"id\": \"credits\""));
    assertTrue(s.contains("8-skip-intro/skip-intro-1.0.0.nx"));
    assertTrue(s.contains("vault-signing-private.pem"));
}
```

- [ ] **Step 2: Run it to verify it fails**

Run: `./gradlew.bat testDebugUnitTest --tests "neel.nex.player.modules.skipintro.SkipIntroGuardTest" -q`
Expected: FAIL (file not found).

- [ ] **Step 3: Write `make_art.py`, the pack script and the VAPT line.**

- [ ] **Step 4: Run all unit tests**

Run: `./gradlew.bat testDebugUnitTest -q --continue`
Expected: only the 2 known SMB Server failures (`SmbProtocolTest.traversalAndAdsRefused`, `SmbServerGuardTest.packScriptAndArtwork`).

- [ ] **Step 5: Pack and validate**

Run: `JAVAC="/c/Program Files/Java/jdk-17/bin/javac" TMPDIR=<C:/ temp dir> bash tools/pack-skipintro-nx.sh`
Expected: `OK neel.nex.skipintro 1.0.0 (signed .nx, contract v1)` and fingerprint `029233afe05c63531ab3f6dd20b96491360f99d34091329e59281095d0992921`.

- [ ] **Step 6: Commit**

```bash
git add -- modules-src/skipintro tools/pack-skipintro-nx.sh docs/VAPT.md app/src/test/java/neel/nex/player/modules/skipintro
git commit -m "Skip Intro module: artwork, pack script (official key, signature v2), VAPT note" -- modules-src/skipintro tools/pack-skipintro-nx.sh docs/VAPT.md app/src/test/java/neel/nex/player/modules/skipintro
```

---

### After the tasks: phone test (Chitrarth)

Install `skip-intro-1.0.0.nx` on 5.1.0. Mark intro start/end on one episode; play the next episode in that folder (skips with "Intro skipped"); seek into the intro (no skip); resume a file inside the intro (no skip); mark credits and watch them jump to the end and Up next; both feature switches; Auto-skip switch per folder; Edit with a bad time; Clear; an SMB folder. Publish to NexPlayerModules only after this passes.
