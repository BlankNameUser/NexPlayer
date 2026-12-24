# Updates Module Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Move the in-app update checker into an official `neel.nex.updates` .nx module, with three small host hooks, and delete the checker from the app.

**Architecture:** The host gains:
- an app-start event (`ModuleHost.AppEvents`);
- a per-module attention dot (`setAttention`);
- a self-update-only install call (`installAppUpdate`, permission `app-update`).

The module ports `UpdateChecker`/`UpdateDialog` logic into pure, tested helpers plus a screen. The app keeps only a GitHub link in About and a one-time "updates moved" note.

**Tech Stack:** Android Java, JUnit 4 (JVM tests, `returnDefaultValues = true`), org.json, nxpack (Python) in `../NexplayerModuleDevelopmentKit`.

**Spec:** `docs/superpowers/specs/2026-12-18-updates-module-design.md`

## Global Constraints

- Branch `feature`. Commit with no Claude co-author line (user rule). Push nothing.
- Contract additions are 5.1, additive; modules using them declare `"minHost": 77`.
- Permission name: `app-update`. Module id: `neel.nex.updates`, version `1.0.0`, features `daily-check` and `install` (both default on).
- Install folder: `new File(context.getFilesDir(), "updates")`. FileProvider entry: `<files-path name="updates" path="updates/"/>`.
- GitHub API: `https://api.github.com/repos/OverhaulxNeel/NexPlayer/releases/latest`. Releases page: `https://github.com/OverhaulxNeel/NexPlayer/releases/latest`.
- Download caps: asset size + 1 MB when the size is known, and never more than 300 MB. HTTPS only on every redirect hop.
- Module prefs file: `nexplayer_updates`. Attention pref key: `module_attention_<id>` in host prefs.
- Old host keys to remove: `update_check_day`, `update_tag`, `update_release_url`, `update_changelog`, `update_apk_name`, `update_apk_url`, `update_apk_size`, `update_download_id`.
- One-time note copy, exact: "Update checks are now an optional module. Install Updates from the Modules tab, or check GitHub in About."
- Signing key path: `../module-keys/vault-signing-private.pem`. The signature is v2.
- Unit test command:

  ```
  ./gradlew :app:testDebugUnitTest
  ```

  Two failures are known and are not ours: `SmbProtocolTest.traversalAndAdsRefused` and `SmbServerGuardTest.packScriptAndArtwork`.
- Pack command:

  ```
  JAVAC="/c/Program Files/Java/jdk-17/bin/javac" TMPDIR=<scratchpad>/packtmp bash tools/pack-updates-nx.sh
  ```

## Review Focus

1. **A module without `app-update` calls `installAppUpdate`:** it must be refused before any file or system access. Tested in Task 3.
2. **The module lies about a path:** for example `files/updates/../vault/x.apk` or a symlink. The canonical check must refuse it. Tested in Task 3.
3. **A redirect from GitHub to `http://`:** the download must stop without writing a partial `.apk`. Tested in Task 5.
4. **The app is updated while the dot is on:** after the update the installed version ≥ the stored tag. The dot and the stored release must clear on the next launch, even on an already-checked day. Tested in Task 5.
5. **A fresh install versus an upgrade from 5.0.x:** the note shows only when an old `update_*` key exists, and only once. Tested in Task 7.

---

### Task 1: App-start event for modules

**Files:**
- Modify: `app/src/main/java/neel/nex/player/modules/host/ModuleHost.java` (nested interface)
- Create: `app/src/main/java/neel/nex/player/ModuleAppEvents.java`
- Modify: `HomeActivity.java`, `MainActivity.java` (call next to the existing `UpdateChecker.maybeDailyCheck`; that call is removed in Task 7)
- Test: `app/src/test/java/neel/nex/player/ModuleAppEventsTest.java`

**Interfaces:**
- Produces: `ModuleHost.AppEvents { void onAppStart(android.content.Context app); }`
- Produces: `final class ModuleAppEvents`, with:
  - `static final ModuleAppEvents DEFAULT`;
  - `boolean start(boolean modulesOn, java.util.List<?> modules, Context app)`, which returns true only on the call that dispatched;
  - `static void appStarted(android.app.Activity a)`, which reads `new Prefs(a).modulesTabShown()` and the `NexModule` of each entry in `ModuleLoader.installed(a)`, then calls `DEFAULT.start(...)` with `a.getApplicationContext()`.

- [ ] **Step 1: Write failing tests.** In `ModuleAppEventsTest`:
  - `dispatchesToAppEventsOnly`: a list holding one recording `AppEvents` and one plain `Object`; `start(true, list, null)` returns true and the recorder was called once.
  - `secondStartDoesNothing`: on the same instance, the second `start` returns false and the recorder count stays 1.
  - `modulesOffDispatchesNothing`: `start(false, ...)` returns false, the recorder count is 0, and a later `start(true, ...)` still dispatches. Being off doesn't use up the once-per-process start.
  - `throwerDoesNotStopOthers`: the first entry throws `RuntimeException` and the second still runs.
- [ ] **Step 2: Run** `./gradlew :app:testDebugUnitTest --tests '*ModuleAppEventsTest*'`. Expected: compilation FAILS, `ModuleAppEvents` is missing.
- [ ] **Step 3: Implement**:
  - the interface in ModuleHost, with javadoc: "main thread; do network work on your own thread; no data, no permission";
  - `ModuleAppEvents`, using an `AtomicBoolean` once-flag that is set only when `modulesOn`;
  - wire `ModuleAppEvents.appStarted(this)` into Home and Main `onCreate`.
- [ ] **Step 4: Run** the same command. Expected: 4 tests PASS.
- [ ] **Step 5: Commit** `Updates module: app-start event for modules`.

### Task 2: Attention dot

**Files:**
- Create: `app/src/main/java/neel/nex/player/ModuleAttention.java`
- Modify:
  - `ModuleHost.java` (method);
  - `HostBridge.java`;
  - `ModuleLoader.java` (`deleteFile` clears);
  - `BottomNav.java` (Modules dot);
  - `res/layout/view_bottom_nav.xml` (wrap `navModulesIcon` in a 24dp FrameLayout with `navModulesDot`, the same as `navSettingsDot`, drawable `@drawable/update_dot`);
  - `ModuleCardView.java` (card dot).
- Test: `app/src/test/java/neel/nex/player/ModuleAttentionTest.java`

**Interfaces:**
- Produces: `ModuleHost`: `boolean setAttention(android.content.Context context, boolean on);`, returns false when the context is null.
- Produces: `final class ModuleAttention` with:
  - `interface Store { boolean get(String id); void set(String id, boolean on); }`;
  - `static Store prefs(Context c)`: host prefs, key `module_attention_<id>`;
  - `static boolean any(Store s, java.util.Collection<String> loadedIds)`;
  - `static void clear(Context c, String id)`.

- [ ] **Step 1: Write failing tests**, using a Map-backed Store:
  - `setThenAny`: set "a" on gives `any(["a","b"])` true;
  - `clearedIsOff`: set then clear gives false;
  - `unloadedModuleNotCounted`: set "gone" on gives `any(["a"])` false;
  - `emptyIdsFalse`.
- [ ] **Step 2: Run** `--tests '*ModuleAttentionTest*'`. Expected: compilation FAILS.
- [ ] **Step 3: Implement**:
  - the class;
  - `HostBridge.setAttention`, which writes for its own `moduleId` only;
  - `ModuleLoader.deleteFile`, which calls `ModuleAttention.clear(c, id)` next to `ModuleFeatureStore.wipe`;
  - BottomNav: in the same place that sets `navSettingsDot`, show `navModulesDot` when `modulesTabShown(a) && ModuleAttention.any(prefs(a), ids of ModuleLoader.installed(a))`, and add ", needs attention" to the Modules item's content description;
  - ModuleCardView: an 8dp dot top-end on the card when that module's flag is on.
- [ ] **Step 4: Run** the tests. Expected: PASS. Run `./gradlew :app:assembleDebug`. Expected: BUILD SUCCESSFUL.
- [ ] **Step 5: Commit** `Updates module: per-module attention dot`.

### Task 3: Self-update install call

**Files:**
- Create: `app/src/main/java/neel/nex/player/UpdateInstallGate.java`
- Modify: `ModuleHost.java`, `HostBridge.java`, `res/xml/file_paths.xml` (add the updates entry and update the header comment)
- Test: `app/src/test/java/neel/nex/player/UpdateInstallGateTest.java`, `SecurityGuardTest.java`

**Interfaces:**
- Produces: `ModuleHost`: `String installAppUpdate(android.app.Activity activity, java.io.File apk);`. Javadoc:
  - it returns null once the system installer opens, else a plain-words reason;
  - it needs `app-update`;
  - the file must be in `files/updates/`;
  - it must be this app's package, signed with this app's key.
- Produces: `final class UpdateInstallGate { static final String PERMISSION = "app-update"; static String check(java.util.List<String> permissions, java.io.File apk, java.io.File updatesDir); }`. It returns null when allowed. Reasons, exact:
  - "This module is not allowed to install updates." (no permission; checked first);
  - "The update file must be in the updates folder." (outside, by `PlayerModuleSlots.insideDir`, or null);
  - "The downloaded update is missing." (not a file).

- [ ] **Step 1: Write failing tests** in `UpdateInstallGateTest` (temp dir as `updatesDir`):
  - `refusedWithoutPermission`: permission refused even for a valid file;
  - `refusedOutsideFolder`: a file in a sibling dir;
  - `refusedDotDotEscape`: `new File(updatesDir, "../x.apk")` with an existing target;
  - `refusedMissing`;
  - `allowedInside`.

  In `SecurityGuardTest`, add `installAppUpdateVerifiesSigner`: `HostBridge.java` source contains `UpdateInstallGate.check` and `SecUtil.verifyUpdateApk`.
- [ ] **Step 2: Run** `--tests '*UpdateInstallGateTest*' --tests '*SecurityGuardTest*'`. Expected: FAIL. The gate test doesn't compile, and the guard assertion fails.
- [ ] **Step 3: Implement** `UpdateInstallGate`, then `HostBridge.installAppUpdate`, in this order:
  1. `UpdateInstallGate.check(permissions, apk, new File(activity.getFilesDir(), "updates"))`;
  2. `SecUtil.verifyUpdateApk`, returning its reason;
  3. on SDK ≥ 26 without `canRequestPackageInstalls`: start `ACTION_MANAGE_UNKNOWN_APP_SOURCES` for this package and return "Allow NexPlayer to install updates, then tap Install again.";
  4. `ACTION_VIEW` with a FileProvider URI (authority `neel.nex.player.fileprovider`), type `application/vnd.android.package-archive`, `FLAG_GRANT_READ_URI_PERMISSION | FLAG_ACTIVITY_NEW_TASK`;
  5. return null.

  Any exception returns "The update could not be opened." and is logged through `NexLog.survived`.
- [ ] **Step 4: Run** the tests. Expected: PASS.
- [ ] **Step 5: Commit** `Updates module: self-update-only install call`.

### Task 4: Contract plumbing (keep rules, Kit)

**Files:**
- Modify: `app/proguard-rules.pro`, `app/src/test/java/neel/nex/player/modules/host/ContractKeepRulesTest.java`
- Modify (Kit repo `../NexplayerModuleDevelopmentKit`):
  - `nxpack`;
  - `tests/test_nxpack.py`;
  - `nexmodule-api/.../ModuleHost.java` (sync from the app copy);
  - `GUIDE.md`.

- [ ] **Step 1: Write failing tests**:
  - in ContractKeepRulesTest: assert that the rules keep `neel.nex.player.modules.host.ModuleHost$AppEvents`, or that an existing `ModuleHost$*` rule covers it. Check first; if it's already covered, the assertion pins it;
  - in `test_nxpack.py`, add `test_51_app_update_permission_and_methods`: a manifest with `permissions: ["app-update"]`, minHost 77, and dex referencing `setAttention`/`installAppUpdate` validates; the same with minHost 76 fails.
- [ ] **Step 2: Run** `--tests '*ContractKeepRulesTest*'` and `cd ../NexplayerModuleDevelopmentKit && python -m unittest discover -s tests`. Expected: the new tests FAIL (or the keep test passes if it's already covered: ledger that).
- [ ] **Step 3: Implement**:
  - the keep rule, if needed;
  - nxpack: add `app-update` to the 5.1 group of `KNOWN_PERMISSIONS`, and add `setAttention`, `installAppUpdate` to `HOST_51_METHODS`. A `ModuleHost$AppEvents` reference must pass `CONTRACT_TYPES` (nested-type handling: check how `ModuleHost$Progress` passes today and match it);
  - the API sync;
  - a GUIDE section "App start, attention dot, self-update".
- [ ] **Step 4: Run** both suites. Expected: PASS.
- [ ] **Step 5: Commit** in both repos: `Updates module: contract plumbing (AppEvents, setAttention, installAppUpdate)`.

### Task 5: Module core (check, state, download helpers)

**Files:**
- Create in `modules-src/updates/java/neel/nex/player/modules/updates/`:
  - `UpdateCheck.java` (port of `UpdateChecker`'s pure parts plus `fetch`);
  - `UpdateState.java`;
  - `DailyCheck.java`;
  - `UpdateDownloader.java`.
- Modify: `app/build.gradle` (test srcDirs add `'../modules-src/updates/java'`)
- Test: `app/src/test/java/neel/nex/player/modules/updates/UpdatesCoreTest.java`. Port the three cases from `UpdateCheckerTest`; that file is deleted in Task 7.

**Interfaces:**
- Produces: `UpdateCheck`:
  - `static final String API`, `RELEASES_PAGE`;
  - `static Result fetch(String versionName)`;
  - `static int compareVersions(String a, String b)`;
  - `static String cleanChangelog(String body)`;
  - `static String safeFileName(String name)`;
  - `static String formatSize(long bytes)`;
  - `static Result parse(String json)`, which `fetch` uses;
  - `static final class Result { boolean ok; String tag, releaseUrl, changelog, apkName, apkUrl; long apkSize; }`.
- Produces: `UpdateState`:
  - `interface Store { String get(String k); long getLong(String k); void put(String k, String v); void putLong(String k, long v); void remove(String... k); }`;
  - `static Store prefs(Context c)` (file `nexplayer_updates`);
  - accessors `checkDay()`, `tag()`, `releaseUrl()`, `changelog()`, `apkName()`, `apkUrl()`, `apkSize()`;
  - `saveRelease(Result)`, `clearRelease()`, `setCheckDay(String)`;
  - constructor `UpdateState(Store)`.
- Produces: `DailyCheck`:
  - `interface Fetcher { UpdateCheck.Result fetch(String installed); }`;
  - `static Boolean run(UpdateState s, String today, String installed, Fetcher f)`. It returns the attention value to set (`TRUE`/`FALSE`), or null to leave it unchanged.
- Produces: `UpdateDownloader`:
  - `static boolean hopAllowed(String url)`: https only;
  - `static long cap(long assetSize)`;
  - `static boolean sizeOk(long got, long assetSize)`;
  - `static File dir(Context c)`, which is `files/updates`;
  - a static progress holder `State { volatile long done, total; volatile boolean running; volatile String error; volatile File result; }`;
  - `static void start(Context c, String url, String name, long size)`.

- [ ] **Step 1: Write failing tests** in UpdatesCoreTest:
  - `newerVersionWins`, `equalOrOlderDoesNotWin`, `changelogMarkdownCleaned` (copied from `UpdateCheckerTest`, pointed at `UpdateCheck`);
  - `parsePicksHttpsApkAsset`: JSON with an `http://` .apk asset and an `https://` .apk asset gives the https one; with only http, `apkUrl` is null and `ok` is true;
  - `dailyCheckSkipsCheckedDay`: same day, the fetcher is not called, the result is null;
  - `dailyCheckClearsWhenCaughtUp`: same day, stored tag `5.1.0`, installed `5.1.0` gives FALSE and `tag()` is empty;
  - `dailyCheckNewerSetsAttention`: fetch returns `v5.2.0`, installed `5.1.0` gives TRUE, the day is stored and the tag saved;
  - `dailyCheckFailureLeavesDayUnmarked`: fetch `ok=false` gives null and `checkDay()` is unchanged;
  - `hopRefusesHttp`: `hopAllowed("http://x")` false and `https://objects.githubusercontent.com/...` true;
  - `capBounds`: `cap(10_000_000)` is 11_048_576; `cap(0)` and `cap(900_000_000)` are 314_572_800;
  - `sizeMustMatch`: `sizeOk(5,5)` true, `sizeOk(4,5)` false, `sizeOk(7,0)` true.
- [ ] **Step 2: Run** `--tests '*UpdatesCoreTest*'`. Expected: compilation FAILS.
- [ ] **Step 3: Implement**:
  - port `UpdateChecker` (the apk asset scoring and readAll stay private), keeping the UA string as `"NexPlayer-Updates/1.0.0"`;
  - `DailyCheck.run` follows the spec's behaviour list exactly;
  - the downloader writes `<safeName>.part` on a single worker thread, checks `hopAllowed` on each manual redirect (`setInstanceFollowRedirects(false)`, at most 5 hops), stops past `cap`, checks `sizeOk`, then renames to `.apk`. It deletes the dir's old contents first, and deletes the `.part` on any failure.
- [ ] **Step 4: Run** the tests. Expected: 12 PASS.
- [ ] **Step 5: Commit** `Updates module: core (check, state, daily check, download helpers)`.

### Task 6: Module entry and screen

**Files:**
- Create in `modules-src/updates/java/neel/nex/player/modules/updates/`: `UpdatesModule.java`, `UpdatesScreen.java`, `UpdatesSettingsView.java`
- Test: `app/src/test/java/neel/nex/player/modules/updates/UpdatesGuardTest.java`

**Interfaces:**
- Consumes: Tasks 1–3 host calls, and the Task 5 classes.
- Produces: `public final class UpdatesModule implements NexModule, NexModuleSettings, ModuleHost.AppEvents`, with entry `neel.nex.player.modules.updates.UpdatesModule`. Follow `SubtitlesModule` for features and the settings page.

- [ ] **Step 1: Write failing guard tests** (source-reading, the same style as `SubtitlesGuardTest`):
  - `onlyHttpsAndOfficialRepo`: the sources contain no `http://`, and `UpdateCheck` contains the exact API constant;
  - `installGoesThroughHost`: `UpdatesScreen` calls `installAppUpdate` and never `ACTION_VIEW` with the package-archive type;
  - `dailyCheckOffThread`: `UpdatesModule.onAppStart` checks `featureEnabled(app, "daily-check")` and starts a thread or executor;
  - `noHostInternals`: no import of `neel.nex.player.` outside `neel.nex.player.modules.host.` and the module's own package.
- [ ] **Step 2: Run** `--tests '*UpdatesGuardTest*'`. Expected: FAIL (the files are missing).
- [ ] **Step 3: Implement**:
  - `onAppStart`: an AtomicBoolean in-flight guard; on a background thread, `DailyCheck.run(...)`, then `host.setAttention(app, value)` when the value is non-null. `installed` comes from `PackageManager.getPackageInfo(...).versionName`;
  - `UpdatesScreen`, with rows per the spec:
    - "Check now" runs `UpdateCheck.fetch` and stores or clears the release, then sets attention;
    - Download/Install, polling `UpdateDownloader.State` every 500 ms while it's showing;
    - Install calls `host.installAppUpdate(activity, file)`. A non-null reason is shown; if it's a signer or package refusal, the file is deleted and the button reads "Download again";
    - with `install` off, only "Open release page";
    - the release URL must start with `https://github.com/`, else use `RELEASES_PAGE`;
  - opening the screen while the installed version ≥ the stored tag clears the release and the attention;
  - `removalPrompt`: "Nothing is lost. Update checks stop until you install this module again.";
  - `onRemove` (or equivalent): delete `UpdateDownloader.dir` and the prefs file.
- [ ] **Step 4: Run** the guard tests and the full suite. Expected: PASS, apart from the 2 known SMB failures.
- [ ] **Step 5: Commit** `Updates module: entry, screen, settings`.

### Task 7: Remove the checker from the app; About link; one-time note

**Files:**
- Delete:
  - `UpdateChecker.java`;
  - `UpdateDialog.java`;
  - `app/src/test/java/neel/nex/player/UpdateCheckerTest.java`;
  - the update methods in `Prefs.java` (lines ~156–185);
  - `navSettingsDot`;
  - `rowUpdateDot`;
  - the `about_update_*` strings that are no longer referenced (in every `values*/strings.xml`).
- Modify:
  - `AboutActivity.java`;
  - `SettingsActivity.java` (drop the dot block ~335–350);
  - `BottomNav.java` (drop the Settings dot code);
  - `HomeActivity.java` and `MainActivity.java` (drop `maybeDailyCheck`, add the note);
  - `SecurityGuardTest.java` (drop the UpdateDialog assertion).
- Create: `app/src/main/java/neel/nex/player/UpdatesMovedNote.java`
- Test: `app/src/test/java/neel/nex/player/UpdatesMovedNoteTest.java`

**Interfaces:**
- Produces: `final class UpdatesMovedNote` with:
  - `static final String[] LEGACY_KEYS` (the 8 keys);
  - `static boolean consume(android.content.SharedPreferences sp)`: true if any legacy key existed, and it removes all of them;
  - `static void maybeShow(android.app.Activity a)`: when `consume(...)` is true, an AlertDialog with the exact copy and OK.

- [ ] **Step 1: Write failing tests** in `UpdatesMovedNoteTest`, with a Map-backed fake `SharedPreferences` (a minimal in-test implementation):
  - `upgraderSeesNoteOnce`: `update_tag` present gives true, then false;
  - `freshInstallNoNote`: empty gives false;
  - `allLegacyKeysRemoved`: all 8 present, all gone after `consume`.
- [ ] **Step 2: Run** `--tests '*UpdatesMovedNoteTest*'`. Expected: compilation FAILS.
- [ ] **Step 3: Implement** the note, then the removals:
  - About Updates row: if `ModuleLoader.byId(this, "neel.nex.updates") != null` and Modules are on, `ModuleRegistry.open(this, "neel.nex.updates")`. Otherwise:
    - the value is "Check on GitHub";
    - tapping it is an `ACTION_VIEW` of the releases page;
    - on `ActivityNotFoundException`, a dialog shows the address as text;
  - call `UpdatesMovedNote.maybeShow(this)` where `maybeDailyCheck` was;
  - `grep -rn "UpdateChecker\|UpdateDialog\|updateWaiting\|navSettingsDot\|rowUpdateDot" app/src` must print nothing.
- [ ] **Step 4: Run** the full suite and `./gradlew :app:assembleDebug`. Expected: the suite passes apart from the 2 known SMB failures, and BUILD SUCCESSFUL. Lint must show no missing string ids (they're caught at compile time).
- [ ] **Step 5: Commit** `Updates module: remove the built-in checker; About link; one-time note`.

### Task 8: Pack, backup rules, test version, docs

**Files:**
- Create: `tools/pack-updates-nx.sh` (copy `pack-subtitles-nx.sh`), `modules-src/updates/make_art.py` (copy the subtitles one, with a new glyph: an arrow into a tray)
- Modify:
  - `res/xml/backup_rules.xml` and `data_extraction_rules.xml`: exclude the sharedpref `nexplayer_updates.xml` and the file `updates/`;
  - `app/build.gradle`: `versionName project.findProperty('testVersionName') ?: '5.1.0'`;
  - `docs/VAPT.md`, `MODULE_BOUNDARY.md`;
  - `MODULES_PLAN.md` (untracked; edit, never commit).
- Test: `app/src/test/java/neel/nex/player/modules/updates/UpdatesGuardTest.java` (add cases)

- [ ] **Step 1: Write failing guard tests**:
  - `packScriptManifest`: `tools/pack-updates-nx.sh` contains `"id": "neel.nex.updates"`, `"minHost": 77`, `"app-update"`, `"daily-check"`, `"install"`, and the output path `nx-test-kit/7-updates/updates-1.0.0.nx`;
  - `backupExcludesUpdates`: both XML files contain `nexplayer_updates.xml` and `updates/`.
- [ ] **Step 2: Run** `--tests '*UpdatesGuardTest*'`. Expected: the 2 new cases FAIL.
- [ ] **Step 3: Implement**:
  - the script: manifest per the Global Constraints, permissions `["app-update"]`, accent `#3D8BFD`, description "Daily check for NexPlayer updates, with changelog and one-tap install.";
  - the art;
  - the rules;
  - the gradle property;
  - the docs.
- [ ] **Step 4: Run**:
  - the tests;
  - the pack command;
  - `python ../NexplayerModuleDevelopmentKit/nxpack validate ../nx-test-kit/7-updates/updates-1.0.0.nx`;
  - `./gradlew :app:assembleDebug -PtestVersionName=5.0.0`.

  Expected: PASS, "OK", BUILD SUCCESSFUL.
- [ ] **Step 5: Commit** `Updates module: pack script, backup rules, test version property, docs`. Copy the .nx to `../NexPlayerModules`, add a README line, and commit there.

## Closing checks (after Task 8)

- The full suite: only the 2 known SMB failures.
- `grep -rn "api.github.com" app/src/main` prints nothing.
- The Kit suite is OK.
- Device prep:
  - copy `updates-1.0.0.nx` to `/sdcard/Download/NexModules/7-updates/` (use `MSYS_NO_PATHCONV=1`, then a media-scan broadcast);
  - build the debug APK with `-PtestVersionName=5.0.0` for the phone test in the spec.
