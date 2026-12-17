# Subtitles Module Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Remove the dead OpenSubtitles classes from the APK and ship subtitle downloads as the `neel.nex.subtitles` module, with auto re-attach on replay.

**Architecture:** App side: delete three dead classes, harden `playerAddSubtitle` to app-private files, and add two optional pieces to the 5.1 contract: a player-screen start callback and module rows in the subtitle panel. Module side: pure-Java core (API client, index, query/hash helpers; unit-tested on the JVM), an Android Keystore secret box, and an entry class implementing `NexModuleTrackActions`, `NexModuleSettings`, `ModuleHost.PlayerEvents` and the new `ModuleHost.PlayerScreenEvents`.

**Tech Stack:** Java 17 source, Android SDK 34, JUnit 4, libVLC (host side), nxpack (Kit) for signing.

**Spec:** `docs/superpowers/specs/2026-12-17-subtitles-module-design.md`

## Global Constraints

- Module id `neel.nex.subtitles`, version `1.0.0`, versionCode 1, `"contract": 1`, `"minHost": 77`, `"signing": 2`, official key `../module-keys/vault-signing-private.pem` (never copied into any repo).
- Manifest permissions: `["player-controls", "player-events"]`. Features: `download` (default true), `auto-attach` (default true).
- Module storage: folder `files/subtitles/`, prefs `nexplayer_subtitles`. NOT `subtitle_module` — `NexPlayerApp` wipes that name on every start and that wipe stays.
- Keystore alias `nexplayer-subtitles-key`, AES-256-GCM; key deleted in `onRemove`.
- Endpoint `https://api.opensubtitles.com/api/v1` only; every request and download link HTTPS.
- Subtitle size cap 5 MiB (`5L * 1024 * 1024`, same as host `PlayerModuleSlots.MAX_SUBTITLE_BYTES`); zip cap 200 entries; accepted extensions `.srt .ass .ssa .vtt .sub`.
- Video identity = SHA-256 of the sanitized URI the host passes (no login, query or fragment).
- Never log or store API key, password or token in plain text.
- Commits: no Claude co-author line (user rule).
- Unit tests: `./gradlew :app:testDebugUnitTest`; the 3 known Neel-side failures may remain, nothing new may fail.

## Review Focus

- Network down / API 401 / 429 while the dialog is open → readable message in the dialog, player keeps playing. (Task 4 test: `request` error mapping.)
- SMB video (no local file) → no moviehash, query-only search, no crash reading the file. (Task 4 test: `movieHash` of a non-file returns "".)
- Downloaded file deleted from Settings while its video is open → auto re-attach skips missing files. (Task 4 test: index drops entries whose file is gone.)
- Module switched off mid-playback or feature `auto-attach` off → no attach on next start. (Task 6 guard test.)
- Server returns a zip with `../` names or > 200 entries or > 5 MiB → refused, nothing written outside `files/subtitles/`. (Task 4 tests ported from `VaptHardeningTest`.)

---

### Task 1: Remove the dead subtitle classes from the app

**Files:**
- Delete: `app/src/main/java/neel/nex/player/SubtitleModuleApi.java`, `SubtitleModuleDialog.java`, `SubtitleModuleStore.java`
- Delete: `app/src/test/java/neel/nex/player/SubtitleModuleGuardTest.java`
- Modify: `app/src/test/java/neel/nex/player/VaptHardeningTest.java` (remove the subtitle cases and helpers only; they are re-created in Task 4)
- Keep unchanged: the wipe in `NexPlayerApp.java` and the `subtitle_module` excludes in `backup_rules.xml` / `data_extraction_rules.xml`

- [ ] **Step 1:** Record the baseline: run `./gradlew :app:testDebugUnitTest`, note the failing test names.
- [ ] **Step 2:** Delete the files above; strip the subtitle cases from `VaptHardeningTest` (if the class is left with no tests, delete it).
- [ ] **Step 3:** `grep -rn "SubtitleModule" app/src` → no hits except the `subtitle_module` strings in `NexPlayerApp` and the XML rules.
- [ ] **Step 4:** `./gradlew :app:assembleDebug :app:testDebugUnitTest` → builds; failures are the baseline minus any `SubtitleModuleGuardTest` ones.
- [ ] **Step 5:** Commit `Phase 3.1: remove dead OpenSubtitles classes from the app`.

### Task 2: `playerAddSubtitle` only accepts app-private files

**Files:**
- Modify: `app/src/main/java/neel/nex/player/PlayerModuleSlots.java`, `HostBridge.java`
- Test: `app/src/test/java/neel/nex/player/PlayerModuleSlotsTest.java`

**Interfaces:**
- Produces: `static boolean PlayerModuleSlots.insideDir(File file, File dir)` — true only when `file`'s canonical path starts with `dir`'s canonical path + separator; false on any `IOException` or null.

- [ ] **Step 1: Failing test** `subtitleMustLiveInAppFiles`, using a JUnit `TemporaryFolder` as `dir`:
  - `insideDir(new File(dir, "subtitles/a.srt"), dir)` → true
  - `insideDir(new File(dir, "../outside.srt"), dir)` → false
  - `insideDir(new File(dir.getParentFile(), "x.srt"), dir)` → false
  - `insideDir(dir, dir)` → false; `insideDir(null, dir)` → false
- [ ] **Step 2:** Run `./gradlew :app:testDebugUnitTest --tests "*PlayerModuleSlotsTest*"` → FAIL (no method).
- [ ] **Step 3:** Implement `insideDir`; in `HostBridge.playerAddSubtitle` return false unless `PlayerModuleSlots.insideDir(file, activity.getFilesDir())`, before the existing `acceptableSubtitle` check. Update the `ModuleHost.playerAddSubtitle` javadoc: "inside the app's private files folder".
- [ ] **Step 4:** Same test command → PASS.
- [ ] **Step 5:** Commit `Host: playerAddSubtitle only takes files from app-private storage`.

### Task 3: Player-screen start callback (contract v1, additive)

**Files:**
- Modify: `app/src/main/java/neel/nex/player/modules/host/ModuleHost.java`, `PlayerEventHub.java`, `PlayerStartChunk.java`, `MODULE_BOUNDARY.md`
- Test: `app/src/test/java/neel/nex/player/PlayerEventHubTest.java`

**Interfaces:**
- Produces, in `ModuleHost`:
  ```java
  /** Optional: the PlayerEvents object a module registers may also
   *  implement this to get the player screen when a file starts, e.g.
   *  to attach a subtitle. Same permission, thread and sanitizing as
   *  onStart; called right after onStart. */
  interface PlayerScreenEvents {
      void onPlayerScreenStart(Activity player, String uri, String title);
  }
  ```
- Changes: `PlayerEventHub.Session.start(android.app.Activity player, String uri, String title, long durationMs)`; `player` may be null (tests), then only `onStart` fires.
- Keep rules: already covered by `-keep public interface ...ModuleHost$*`; no proguard edit.

- [ ] **Step 1: Failing tests** in `PlayerEventHubTest` (`new android.app.Activity()` works on the JVM: `unitTests.returnDefaultValues = true`):
  - `screenStartGetsActivityAfterOnStart`: a recording listener implementing both interfaces; `start(activity, "smb://u:p@host/share/a.mkv?x#y", "A", 0)` → calls in order `onStart`, `onPlayerScreenStart`; the latter got the same `activity` and uri `smb://host/share/a.mkv`.
  - `screenStartSkippedWithoutActivity`: `start(null, ...)` → `onStart` called, `onPlayerScreenStart` not.
  - `plainPlayerEventsListenerStillWorks`: a listener implementing only `PlayerEvents` gets `onStart` and nothing breaks.
  - `screenStartListenerThatThrowsIsSkipped`: first listener throws in `onPlayerScreenStart`, the second still gets it.
- [ ] **Step 2:** `./gradlew :app:testDebugUnitTest --tests "*PlayerEventHubTest*"` → FAIL.
- [ ] **Step 3:** Implement: add the interface; in `Session.start` after the `onStart` loop, for each listener `instanceof ModuleHost.PlayerScreenEvents` and `player != null`, call it in its own try/catch (`warn`). Update existing `start(...)` callers/tests to the new signature; `PlayerStartChunk.moduleEventsPlaying` passes `(android.app.Activity) this`.
- [ ] **Step 4:** Same command → PASS; full suite unchanged otherwise.
- [ ] **Step 5:** Add one line to `MODULE_BOUNDARY.md` under player events; commit `Modules 5.1: PlayerScreenEvents (player screen on file start)`.

### Task 3b: Subtitle-panel rows for modules (`NexModuleTrackActions`)

**Files:**
- Create: `app/src/main/java/neel/nex/player/modules/host/NexModuleTrackActions.java`, `app/src/main/java/neel/nex/player/TrackActionSlots.java`
- Modify: `PlayerModuleControls.java` (collect entries, add rows), `PlayerPanelChunk.java` (call the hook after the "Off" row), `PlayerActivity.java` (implement the hook), `app/proguard-rules.pro`, `MODULE_BOUNDARY.md`
- Test: `app/src/test/java/neel/nex/player/TrackActionSlotsTest.java`, `modules/host/ContractKeepRulesTest.java`

**Interfaces:**
- Produces, contract (5.1, additive, declare "minHost"):
  ```java
  public interface NexModuleTrackActions extends NexModule {
      final class TrackAction {
          public final String id, label, featureId;   // id [a-z0-9_-]{1,32}
          public TrackAction(String id, String label, String featureId) { ... }
      }
      /** Rows under the subtitle column of Audio & Subtitles. */
      List<TrackAction> subtitleActions();
      /** Called after the panel closed. Main thread. */
      void onTrackAction(Activity player, String actionId);
  }
  ```
  Needs "player-controls" on the manifest; phones only (TV loads no modules).
- `TrackActionSlots.Entry(String moduleId, NexModuleTrackActions m)`; `TrackActionSlots.Row(Entry entry, TrackAction action)`; `static List<Row> rows(List<Entry> entries, PlayerModuleSlots.FeatureCheck check)`: module order, skips null/blank label, bad id, feature off, and the whole module if `subtitleActions()` throws; label trimmed to 40 chars. `static void run(Row r, Activity player)`: try/catch, logs and swallows.
- `PlayerPanelChunk`: `protected abstract void addModuleSubtitleRows(LinearLayout col, Runnable closePanel);` called right after the "Off" row; `PlayerActivity` implements it as `moduleControls.addSubtitleRows(col, closePanel)`, which adds each row with `addTrackRow(col, "⬇ " + label, false, ...)`, then on tap `closePanel.run()` and `TrackActionSlots.run(row, player)`.

- [ ] **Step 1: Failing tests** `TrackActionSlotsTest`:
  - two fake modules, A with rows `dl` (feature `download` on) and `x` (feature off) -> `rows` returns only A/`dl`
  - a module whose `subtitleActions()` throws is skipped, the next one still listed
  - id `"Bad Id!"` or blank label -> skipped; 50-char label -> 40 chars
  - `run` with a module that throws in `onTrackAction` -> no exception escapes
  - `ContractKeepRulesTest`: `assertKept(r, "NexModuleTrackActions")`
- [ ] **Step 2:** `./gradlew :app:testDebugUnitTest --tests "*TrackActionSlotsTest*" --tests "*ContractKeepRulesTest*"` -> FAIL.
- [ ] **Step 3:** Implement; keep rules `-keep public interface neel.nex.player.modules.host.NexModuleTrackActions { *; }` and `-keep public class neel.nex.player.modules.host.NexModuleTrackActions$* { *; }`; `PlayerModuleControls` collects `NexModuleTrackActions` modules with the same filter it uses for `NexModulePlayerControls` (not TV, Modules on, "player-controls").
- [ ] **Step 4:** Same command -> PASS; `./gradlew :app:assembleDebug` builds.
- [ ] **Step 5:** MODULE_BOUNDARY.md line; commit `Modules 5.1: module rows in the subtitle panel (NexModuleTrackActions)`.

### Task 4: Module core — API client, index, helpers (pure Java)

**Files:**
- Create: `modules-src/subtitles/java/neel/nex/player/modules/subtitles/OpenSubtitlesClient.java`, `SubtitleIndex.java`, `SubtitleText.java`
- Modify: `app/build.gradle` (add `'../modules-src/subtitles/java'` to test `srcDirs`)
- Test: `app/src/test/java/neel/nex/player/modules/subtitles/SubtitlesCoreTest.java`

**Interfaces:**
- `SubtitleText` (static, no Android): `String queryFromTitle(String)`, `String safeName(String)`, `String movieHash(File)` ("" when not a readable file or < 128 KiB), `String videoKey(String sanitizedUri)` (SHA-256 hex), `byte[] readCapped(InputStream, int max)`, `byte[] unzipFirstSubtitle(byte[])`, constants `MAX_BYTES = 5 * 1024 * 1024`, `MAX_ZIP_ENTRIES = 200`. Bodies ported from the deleted `SubtitleModuleApi` (git show HEAD~N), cap changed to 5 MiB.
- `OpenSubtitlesClient`: `interface Secrets { String apiKey(); String username(); String password(); String token(); void saveToken(String t); void clearToken(); }`; constructor `(Secrets s, String userAgent)`; `List<Result> search(String query, String lang, String movieHash)`, `File download(Result r, File destDir)`, `void login()`; nested `Result` and `ApiException(int code, String msg)` as before. Error mapping as before (401/403 key rejected, 429 quota), and add: `IOException` → `ApiException(0, "No connection to OpenSubtitles")`. Port the 401 re-login retry, but at most once per request. User-Agent `"NexPlayer Subtitles v1.0.0"`.
- `SubtitleIndex`: JSON index over a `java.io.File` (`files/subtitles/index.json`): `Entry {videoKey, title, fileName, path, language, release, downloadedAt, selected}`; `List<Entry> all()` (drops entries whose file is gone), `List<Entry> forVideo(String key)`, `Entry chosen(String key)` (selected and present, else null), `void add(Entry e)` (deselects others for the key), `void select(Entry e)`, `int delete(List<Entry>)`, `int cleanAll()`, `long totalBytes()`. Uses `org.json` (on the JVM via the existing `testImplementation 'org.json:json:20240303'`).

- [ ] **Step 1: Failing tests** in `SubtitlesCoreTest`:
  - `queryFromTitle("Severance.S01E01.1080p.WEB-DL.x265.mkv")` → `"Severance S01E01"`
  - `safeName("subtitle")` → `"subtitle.srt"`; `safeName("../x.srt")` → `".._x.srt"` (no separator survives)
  - `unzipFirstSubtitle(zip("../../evil.srt", srt))` → bytes equal `srt`
  - zip with an entry of `MAX_BYTES + 1` bytes → `ApiException` "too large"; zip with 201 entries → `ApiException` "too many"
  - `movieHash(new File("nope"))` → `""`
  - `videoKey("smb://host/share/a.mkv")` is 64 hex chars and stable
  - index: add two entries for key K → only the second `selected`; delete the second's file on disk → `chosen(K)` is null and `all()` has 1 entry; `cleanAll()` empties the folder
- [ ] **Step 2:** `./gradlew :app:testDebugUnitTest --tests "*SubtitlesCoreTest*"` → FAIL.
- [ ] **Step 3:** Implement the three classes.
- [ ] **Step 4:** Same command → PASS.
- [ ] **Step 5:** Commit `Subtitles module: OpenSubtitles client, index and helpers (+tests)`.

### Task 5: Module secrets (Android Keystore)

**Files:**
- Create: `modules-src/subtitles/java/neel/nex/player/modules/subtitles/SubtitleSettings.java`
- Test: `app/src/test/java/neel/nex/player/modules/subtitles/SubtitlesGuardTest.java` (source-reading guard, like `PlayerControlsGuardTest`)

**Interfaces:**
- `SubtitleSettings implements OpenSubtitlesClient.Secrets`; `SubtitleSettings(Context)`; `boolean save(String apiKey, String user, String pass, String lang)` (false if sealing fails, never stores plain text, clears token); `String language()` (default `"en"`); `void wipe()` (prefs cleared, `files/subtitles/` deleted, Keystore alias deleted). Pattern copied from `modules-src/smbserver/.../SmbSettings.java` (`getKey()`, GCM, 12-byte IV prefixed, Base64).

- [ ] **Step 1: Failing guard test** `secretsAreSealedWithModuleKey`: source contains `"nexplayer-subtitles-key"`, `"AndroidKeyStore"`, `"AES/GCM/NoPadding"`, `"nexplayer_subtitles"`, `deleteEntry`; does NOT contain `"subtitle_module"` or `Log.`.
- [ ] **Step 2:** Run `--tests "*SubtitlesGuardTest*"` → FAIL.
- [ ] **Step 3:** Implement `SubtitleSettings`.
- [ ] **Step 4:** Same command → PASS.
- [ ] **Step 5:** Commit `Subtitles module: Keystore-sealed settings`.

### Task 6: Module entry, player dialog, settings view

**Files:**
- Create: `modules-src/subtitles/java/neel/nex/player/modules/subtitles/SubtitlesModule.java`, `SubtitleDialog.java`, `SubtitleSettingsView.java`
- Test: extend `SubtitlesGuardTest`

**Interfaces:**
- Consumes: Tasks 3, 3b, 4, 5; `ModuleHost.featureEnabled`, `registerPlayerEvents`, `playerAddSubtitle`, `palette`.
- `SubtitlesModule implements NexModuleTrackActions, NexModuleSettings, ModuleHost.PlayerEvents, ModuleHost.PlayerScreenEvents`:
  - `onLoad`: keep host, `host.registerPlayerEvents(this)`.
  - `subtitleActions` → one `TrackAction("download", "Download subtitles", "download")`.
  - `onTrackAction` → `SubtitleDialog.show(player, host, settings, index, currentUri, currentTitle)`.
  - `onStart(uri, title, len)` stores `currentUri/currentTitle`; `onPlayerScreenStart(player, uri, title)`: if `host.featureEnabled(player, "auto-attach")` and `index.chosen(videoKey(uri))` exists → `host.playerAddSubtitle(player, file, true)`. Network never touched here.
  - `createSettings` → `SubtitleSettingsView.create(activity, host, settings, index)`; `createScreen` → same view (module card tap).
  - `removalPrompt` → "Your API key, login and every downloaded subtitle will be deleted."; `onRemove` → `settings.wipe()`, `{1,0}`.
- `SubtitleDialog`: as described in the spec (past downloads first, language spinner with the old 10 languages, query field prefilled with `queryFromTitle(title)`, results list; search/download on a background executor; results posted to the UI thread; errors shown inline). Local file = uri starting with `/` or `file://` → moviehash; otherwise query only. Download dest `files/subtitles/<videoKey>/`. On success: `index.add`, `playerAddSubtitle(player, file, true)`, toast "Subtitle added".
- `SubtitleSettingsView`: API key (password field) + `HOW_TO` text (port the old copy, "API consumers" step kept), username, password, language spinner, Save; list of downloads (title — language — size) with checkboxes, `Delete selected`, `Clean all` (confirm dialog), total size line. Colours from `host.palette(activity)`.

- [ ] **Step 1: Failing guard tests**: `SubtitlesModule` source contains `registerPlayerEvents`, `"auto-attach"`, `featureEnabled`, `playerAddSubtitle`, `settings.wipe()`; `SubtitleDialog` contains `ExecutorService` or `Executors`, `runOnUiThread`, `movieHash`; `SubtitleSettingsView` contains `"API consumers"`, `"Delete selected"`, `"Clean all"`; no file under `modules-src/subtitles` contains `http://`.
- [ ] **Step 2:** Run `--tests "*SubtitlesGuardTest*"` → FAIL.
- [ ] **Step 3:** Implement the three classes.
- [ ] **Step 4:** Same command → PASS; `./gradlew :app:testDebugUnitTest` → baseline failures only.
- [ ] **Step 5:** Commit `Subtitles module: player button, dialog, settings, auto re-attach`.

### Task 7: Pack, docs, device test

**Files:**
- Create: `tools/pack-subtitles-nx.sh` (copy of `pack-playercontrols-nx.sh`: MOD `modules-src/subtitles`, output `../nx-test-kit/5-subtitles/subtitles-1.0.0.nx`, manifest per Global Constraints, name "Subtitles", description "Search and download subtitles from OpenSubtitles in the player, with your own free API key.", accent `#E07A5F`; add `[ -n "${ANDROID_HOME:-}" ] || { echo "ERROR: set ANDROID_HOME" >&2; exit 1; }`), `modules-src/subtitles/make_art.py` (icon.png 192, banner.png 960x360)
- Modify: `app/src/main/res/xml/backup_rules.xml` and `data_extraction_rules.xml` (exclude `sharedpref nexplayer_subtitles.xml` and `file subtitles/`), `docs/VAPT.md` (module line: endpoint, data stored, permissions; note the APK no longer has an API client), `MODULES_PLAN.md` (3.1 status), `MODULE_BOUNDARY.md` (playerAddSubtitle rule)

- [ ] **Step 1:** Run `JAVAC="/c/Program Files/Java/jdk-17/bin/javac" bash tools/pack-subtitles-nx.sh` → ends with `nxpack validate` OK and a sha256 line.
- [ ] **Step 2:** `./gradlew :app:assembleDebug`, `adb install -r` the arm64 debug APK, push the .nx to `/sdcard/Download/NexModules/5-subtitles/`, media-scan it.
- [ ] **Step 3: Device checks** (user, with logcat capture running): install module → "⬇ Download subtitles" row at the bottom of the subtitle column in Audio & Subtitles; feature `download` off → row gone; no key → dialog asks for key in Settings; with key → search a local video (hash match) and an SMB video (query); download → subtitle shows; close and replay same video → attached automatically; turn `auto-attach` off → not attached; Settings Delete/Clean all; delete module → `files/subtitles` and prefs gone (`adb shell run-as neel.nex.player ls files shared_prefs`).
- [ ] **Step 4:** Commit `Subtitles module: pack script (official key, signature v2), docs, backup rules`.
- [ ] **Step 5:** After the user confirms the device test: copy the .nx to `../NexPlayerModules` with a README line and commit there (push only when the user says).
