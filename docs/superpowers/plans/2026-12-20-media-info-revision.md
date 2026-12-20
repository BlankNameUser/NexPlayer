# Media Info Revision Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Move Media Info from its own ⋮ row and player button into the app's Details screen and the player's ⋯ → Video information, through a new optional 5.2 module hook. Fix the reviewer's wrong-value findings.

**Architecture:**
- **Host:** gets `NexModuleMediaInfo`, an optional interface in contract v1, additive. `MediaInfoSlots` (in package `neel.nex.player`, pure picking logic plus thin glue) chooses the serving module and calls it safely.
  - `DetailsActivity` adds the module's view under its rows.
  - The player's Video information asks the slot first, and falls back to the host dialog.
- **Module:** implements the new interface and drops `NexModuleItemActions` and `NexModulePlayerControls`. It adds `DetailsPart` (inline cards) and keeps `InfoSheet` for the player.
- **Kit:** mirrors the interface and its 5.2 tier.

**Tech Stack:** Android Java, JUnit 4, Python (`nxpack`, `unittest`), Python stdlib art script.

**Spec:** `docs/superpowers/specs/2026-12-20-media-info-module-design.md` (revised, cfce799)

## Global Constraints

- **Repo:** branch `feature`. No Claude co-author line. Don't push. Kit commits are on Kit `main`, local only.
- **Hook:** `public interface NexModuleMediaInfo extends NexModule`, in `app/src/main/java/neel/nex/player/modules/host/`. It needs the `media-info` permission. The first installed module, in install order, with the permission and the feature on serves it.
- **Module manifest:**
  - permissions `["media-info", "player-events"]`;
  - features `{"id":"details","name":"Media info in Details","default":true}` and `{"id":"video-info","name":"Player Video information","default":true}`;
  - description: "See a file's quality and codecs in Details and in the player's Video information: resolution, codec, bit depth, audio and subtitle tracks, and whether this phone decodes it in hardware.";
  - everything else as before (id, 1.0.0, minHost 78, signing 2, accent `#2BB3A3`).
- **Copy, exact:**
  - "MEDIA INFO" (the part's heading)
  - "Reading file…", "Try again", "Copy", "Copied", "Close", "Nothing playing"
  - "✓ Hardware decoding on this phone"
  - "Hardware decoder for this codec and size"
  - "Software decoding: high resolutions may stutter"
- **Fact rules:** as in the spec's "Fact rules" section, with its values.
- **Code limits:** module code imports only `neel.nex.player.modules.host.*` from NexPlayer, and each source file is under 599 lines.
- **Tests:**
  - App: `./gradlew :app:testDebugUnitTest`. Only the 2 known failures are accepted (`SmbProtocolTest.traversalAndAdsRefused`, `SmbServerGuardTest.packScriptAndArtwork`).
  - Kit: `cd ../NexplayerModuleDevelopmentKit && python -m unittest tests.test_nxpack`.

## Review Focus

1. **Module off, removed, switch off, or it throws:** Details and Video information are exactly as today. Tests in Task 1 (`noModuleNoSlot`, `featureOffSkipped`, `throwingModuleFallsBack`).
2. **A module without `media-info`** that implements the interface is never called. Test in Task 1 (`permissionRequired`).
3. **SMB Details:** the module receives the sanitized URI (no login, query or fragment). Test in Task 1 (`smbUriSanitized`).
4. **Details closed while an SMB read runs:** the late result touches nothing. Test in Task 3 (`lateDetailsResultIgnored`).
5. **The profile is known but not in the table** (HEVC 4, H.264 122), or the decoder list is empty: there's no hardware line, never a guessed ✓. Test in Task 2 (`unlistedProfileUnknown`, `emptyListUnknown`).

---

### Task 1: Host hook (`NexModuleMediaInfo`, `MediaInfoSlots`, Details, player, keep rules, Kit)

**Files:**
- Create: `app/src/main/java/neel/nex/player/modules/host/NexModuleMediaInfo.java` and `app/src/main/java/neel/nex/player/MediaInfoSlots.java`
- Modify:
  - `DetailsActivity.java`: add the view under `info` for video and audio files;
  - `PlayerDialogsChunk.java`: case 8 becomes `if (!MediaInfoSlots.videoInfo(this)) showVideoInfoDialog();`;
  - `app/proguard-rules.pro`;
  - `ContractKeepRulesTest.java`;
  - `MODULE_BOUNDARY.md`, `CHANGELOG.md` (5.2.0 entry);
  - Kit: `nexmodule-api/…/NexModuleMediaInfo.java` (LF line endings), `nxpack` (`CONTRACT_52_TYPES` and the second list that names `NexModuleItemActions`), `tests/test_nxpack.py`, `docs/GUIDE.md`.
- Test: `app/src/test/java/neel/nex/player/MediaInfoSlotsTest.java`

**Interfaces:**
- Produces, `NexModuleMediaInfo` (javadoc as in the spec):
  - `String detailsFeature()`
  - `View createDetailsView(Activity a, String uri, String displayName)`
  - `String videoInfoFeature()`
  - `boolean onVideoInfo(Activity player)`
- Produces, `MediaInfoSlots` (package-private, final):
  - `static final String PERMISSION = "media-info"`
  - `static final class Entry { Entry(String moduleId, List<String> permissions, NexModule module) }`
  - `enum Kind { DETAILS, VIDEO_INFO }`
  - `static NexModuleMediaInfo pick(List<Entry> entries, PlayerModuleSlots.FeatureCheck check, Kind k)`: the first entry whose module is a `NexModuleMediaInfo`, has the permission, and whose feature for `k` (non-null) is on. Throwing modules are skipped.
  - `static View detailsView(Activity a, String uri, boolean isSmb, String name)`: picks DETAILS, passes `ItemActionSlots.moduleUri(uri, isSmb)`, catches Throwable → null.
  - `static boolean videoInfo(Activity player)`: picks VIDEO_INFO, catches Throwable → false.
  - The glue builds entries from `ModuleLoader.installed(c)`, and uses the same feature check as `ItemMenu`.

- [ ] **Step 1: Write the failing tests** in `MediaInfoSlotsTest`. Use fake `NexModuleMediaInfo` objects built with `java.lang.reflect.Proxy`, so the `NexModule` methods are stubbed.
  - `noModuleNoSlot`: empty list → null.
  - `firstWithFeatureWins`: two serving modules → the first; with its feature off → the second.
  - `featureOffSkipped`
  - `permissionRequired`: no `media-info` → null.
  - `nonImplementerSkipped`: a plain `NexModule` → null.
  - `nullFeatureSkipped`: `detailsFeature()` returns null → skipped for DETAILS but still usable for VIDEO_INFO.
  - `throwingModuleFallsBack`: `detailsFeature()` throws → skipped.
  - `smbUriSanitized`: `ItemActionSlots.moduleUri("smb://u:p@nas/s/a.mkv?x#y", true)` equals `"smb://nas/s/a.mkv"`. This shows the Details path uses the same sanitizer.
  - Also add an assertion to `ContractKeepRulesTest` for `NexModuleMediaInfo`.
- [ ] **Step 2: Run them to watch them fail.** Run `./gradlew :app:testDebugUnitTest --tests "neel.nex.player.MediaInfoSlotsTest" --tests "neel.nex.player.modules.host.ContractKeepRulesTest"`. Expected: compile failure or the keep-rule assertion fails.
- [ ] **Step 3: Implement.** Add the interface, `MediaInfoSlots`, the Details insertion (as a sibling right after `info` in its parent, only when `!isDirectory && (isVideo() || isAudio())`), the player case 8, the keep rules (`-keep public interface …NexModuleMediaInfo { *; }`) and the docs.
- [ ] **Step 4: Run them to watch them pass.** Same command (expected: PASS), then the full suite (expected: only the 2 known failures).
- [ ] **Step 5: Kit.** Copy the interface, add the type to the nxpack 5.2 lists, and add the test `test_media_info_hook_needs_host_52`: a dex naming `Lneel/nex/player/modules/host/NexModuleMediaInfo;` with minHost 77 is refused, and with 78 it passes. Add a GUIDE line. Run the Kit tests. Expected: all pass.
- [ ] **Step 6: Commit both repos.** The app message is "Host 5.2: NexModuleMediaInfo hook (module part in Details, player Video information takeover)" and the Kit message is "Kit: NexModuleMediaInfo (5.2)".

### Task 2: Fact fixes (`MediaFacts`, `HwCheck`, `PhoneDecoders`)

**Files:**
- Modify: `MediaFacts.java`, `HwCheck.java` and `PhoneDecoders.java` in `modules-src/mediainfo/…`
- Test: `MediaFactsTest.java` and `HwCheckTest.java`

**Interfaces:**
- `MediaFacts` changes:
  - `summary(d, name)` and `sections(d, name)` take the file name (the old one-argument forms are removed). It's used for `mpga` → "MP3" when the name ends in `.mp3`.
  - `static String fileBitrate(ModuleHost.MediaDetails d)` → the text or null.
  - New `boolean profileKnown(String code, int profile)`.
  - The File section adds `Format` and `Bitrate` only, and Size and Length move to `fileExtras(d)` (used by the player sheet only).
  - The hook gives the sheet `sections(d, name, true)` and Details `sections(d, name, false)`. The boolean says whether to include Size and Length.
- `HwCheck.Verdict` adds `HARDWARE_SIZE_ONLY`. `line(HARDWARE_SIZE_ONLY)` is "Hardware decoder for this codec and size".
- `PhoneDecoders.supportsSize` rounds w and h up to `getWidthAlignment()` / `getHeightAlignment()` before `isSizeSupported`.
- `MEDIA_EXT` adds rm, rmvb, asf, divx, f4v, 3gpp, amr, ape, mpc, oga, aif and mid.

- [ ] **Step 1: Write the failing tests.**
  - `MediaFactsTest`:
    - `resolutionBothSides`: 1440×1080→"1080p", 960×720→"720p", 2880×2160→"2160p", 1920×800→"1080p".
    - `mpegNames`: ("mpga", "a.ts")→"MPEG audio", ("mpga", "song.mp3")→"MP3", `mpgv`→"MPEG-1/2", `bdpg`→"PGS".
    - `subtitleNoEmptyParens`: an empty codec plus "eng" → "eng".
    - `bitrateFromSize`: size 4509715660, 7274000 ms → "4.96 Mb/s"-style text from size×8000/duration (assert it equals `rate(4509715660L*8000/7274000)`).
    - `bitrateNotFromOneTrack`: size 0, `d.bitrate` 128000, a video track with bitrate 0 → null.
    - `bitrateWhenAllVideoTracksReport`: size 0, a video track with bitrate 4000000 → `rate(d.bitrate)`.
    - `moreExtensions`: "x.rmvb", "y.ape" → true.
    - `detailsSectionsSkipSizeLength`: `sections(d, name, false)` File lines contain no "Size " or "Length ".
    - Update the existing tests to the new signatures.
  - `HwCheckTest`:
    - `unlistedProfileUnknown`: (hevc, profile 4) and (h264, 122) → UNKNOWN.
    - `emptyListUnknown`
    - `unknownProfileSizeOnly`: now expects HARDWARE_SIZE_ONLY.
    - `lineCopy`: adds the new line.
- [ ] **Step 2: Run them to watch them fail.** Run `./gradlew :app:testDebugUnitTest --tests "neel.nex.player.modules.mediainfo.*"`. Expected: compile or assertion failures.
- [ ] **Step 3: Implement** the rules from the spec.
- [ ] **Step 4: Run them to watch them pass.** Same command. Expected: `MediaFactsTest` and `HwCheckTest` pass. `MediaInfoModuleTest` may fail to compile until Task 3; in that case do Task 3's signature updates in the same commit and note a ruling.
- [ ] **Step 5: Commit** with the message "Media Info module: fact fixes from review (resolution, MPEG names, bitrate, profiles, alignment, formats)".

### Task 3: Module on the new hook (`MediaInfoModule`, `DetailsPart`, sheet guards, pack)

**Files:**
- Create: `modules-src/mediainfo/java/…/DetailsPart.java`
- Modify:
  - `MediaInfoModule.java`
  - `InfoSheet.java` (guard `show()` with `isFinishing()/isDestroyed()`; a `dismissAll()` for the player)
  - `MiScreen.java` (text: "In Details (⋮ → Details)", "In the player: ⋯ → Video information"; badges for `details` / `video-info`)
  - `make_art.py` (drop `assets/info.png`)
  - `tools/pack-mediainfo-nx.sh` (manifest from Global Constraints)
- Test: `MediaInfoModuleTest.java` and `MediaInfoGuardTest.java`

**Interfaces:**
- `MediaInfoModule implements NexModuleMediaInfo, ModuleHost.PlayerEvents, ModuleHost.PlayerScreenEvents`.
  - Constants: `F_DETAILS = "details"`, `F_VIDEO = "video-info"`.
  - `detailsFeature()` → F_DETAILS and `videoInfoFeature()` → F_VIDEO.
  - `onVideoInfo(p)`:
    - `d = host.playerMediaDetails(p)`;
    - d null → open the sheet with the error "Nothing playing";
    - otherwise open and show;
    - always returns true.
  - `createDetailsView(a, uri, name)`: `isMedia(name)` false → null. Otherwise it returns `parts.create(a, name)` and starts `host.readMediaDetails`.
    - On the result: `parts.isAttached(part)` false → ignore; an error → `parts.error(part, text, retry)`; otherwise `parts.show(part, summary, hwLine, sections(d, name, false), copyText)`.
  - The decoder list is warmed on a background `Thread` the first time `createDetailsView` runs. The result is read on the main thread only after the read returns: if it isn't ready yet, it waits up to 1 s on that same background thread before showing.
  - `onStop` → `sheets.dismissAll()`.
  - Test seams: `static Parts parts` (same shape as `Sheets`, plus `isAttached`) and the existing `sheets` and `decoders`.
- `DetailsPart`:
  - a vertical `LinearLayout` with the "MEDIA INFO" heading (accent, small caps);
  - the summary, the hardware line, the progress bar or status, the cards from `MiUi.card`, and Copy;
  - `isAttached` = `isAttachedToWindow()` and the activity is not finishing.

- [ ] **Step 1: Write the failing tests.**
  - `MediaInfoModuleTest` (rewritten):
    - `features`: `detailsFeature()` = "details" and `videoInfoFeature()` = "video-info".
    - `notMediaNoView`: "notes.pdf" → null, and no read.
    - `detailsReadsAndShows`: the uri is passed through; on the callback, `show` gets the summary "1080p · HEVC 10-bit · 5.1 E-AC-3".
    - `detailsErrorRetry`
    - `lateDetailsResultIgnored`
    - `videoInfoUsesPlayer`: name from `onPlayerScreenStart`, show, returns true, no read.
    - `videoInfoNothingPlaying`: returns true and gives the error "Nothing playing".
    - `stopDismissesSheet`
  - `MediaInfoGuardTest`:
    - `packScriptAndArtwork` updated: it contains `"details"`, `"video-info"`, `"media-info"` and `"player-events"`, and does not contain `"item-actions"` or `"player-controls"`. `make_art.py` no longer contains `info.png`.
    - `notItemActionsOrToolButtons`: `MediaInfoModule.java` doesn't contain `NexModuleItemActions` or `NexModulePlayerControls`.
- [ ] **Step 2: Run them to watch them fail.** Run the Task 2 command. Expected: compile or assertion failures.
- [ ] **Step 3: Implement**, then render the art and look at it.
- [ ] **Step 4: Run them to watch them pass, then pack.**
  - Run the Task 2 command and then the full suite. Expected: only the 2 known failures.
  - Pack with `JAVAC="/c/Program Files/Java/jdk-17/bin/javac" TMPDIR=<scratchpad>/packtmp bash tools/pack-mediainfo-nx.sh`. Expected: `OK neel.nex.mediainfo 1.0.0`.
  - Build the host with `./gradlew :app:assembleDebug`. Expected: BUILD SUCCESSFUL.
- [ ] **Step 5: Commit** with the message "Media Info module: lives in Details and the player's Video information (no ⋮ row, no button)".
