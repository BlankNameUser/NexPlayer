# Media Info Module Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Official `neel.nex.mediainfo` module. An MX-style bottom sheet shows a file's quality and codecs, from the ⋮ menu (local + SMB) and from a player button. It includes a hardware-decoding line and a Copy button.

**Architecture:**
- **Pure facts in `MediaFacts`:** names, labels, bit depth, summary and copy text, tested on the JVM.
- **Hardware verdict in `HwCheck`:** pure logic over a small `Decoder` interface. `PhoneDecoders` wraps `MediaCodecList` for real.
- **`MediaInfoModule`:** wires the 5.2 host: `NexModuleItemActions` (⋮ row), `NexModulePlayerControls` (tool button), `PlayerEvents` and `PlayerScreenEvents` (the playing file's name), `readMediaDetails` and `playerMediaDetails`. Tested with a `java.lang.reflect.Proxy` fake host.
- **`InfoSheet`:** draws the sheet. Packed like A-B Repeat.

**Tech Stack:** Android Java (module compiled against the host contract only), JUnit 4, Python stdlib art script, `nxpack` from the Kit.

**Spec:** `docs/superpowers/specs/2026-12-20-media-info-module-design.md`

## Global Constraints

- **Repo:** branch `feature`. No Claude co-author line. Don't push.
- **Manifest:**
  - id `neel.nex.mediainfo`, name "Media Info", version `1.0.0`, versionCode 1, contract 1, `"minHost": 78`, `"signing": 2`, accent `#2BB3A3`.
  - Permissions `["item-actions", "media-info", "player-controls", "player-events"]`.
  - Features `{"id":"menu","name":"⋮ Media info","default":true}` and `{"id":"player","name":"Player button","default":true}`.
  - Description: "See a file's quality and codecs before playing: resolution, codec, bit depth, audio and subtitle tracks, and whether this phone decodes it in hardware."
- **Ruling (spec gap): `player-events` is added.** The player sheet needs the playing file's name, and only `onPlayerScreenStart` gives it. Cost if wrong: one more line on the install warning.
- **Ruling (spec gap): the ⋮ row shows on every file.** The host's item actions don't filter by type. A file whose extension isn't in `MediaFacts.MEDIA_EXT` opens the sheet with "Not a video or audio file" and nothing is read.
- **⋮ row:** `ItemAction("info", "Media info", "info.png", "menu", true, false)`.
- **Tool button:** `ToolButton("info", "Media info", "info.png", "player")`. It replaces no host button.
- **Copy, exact:**
  - "Reading file…"
  - "Not a video or audio file"
  - "Try again", "Copy", "Close", "Copied"
  - "✓ Hardware decoding on this phone"
  - "Software decoding: high resolutions may stutter"
  - "Nothing playing"
- **Sheet privacy:** file name only, never a path, URI or server. The same applies to the copied text.
- **Unknown values are left out:** 0, negative or empty values never produce a line or part.
- **Code limits:** module code imports only `neel.nex.player.modules.host.*` from NexPlayer, and each source file is under 599 lines.
- **Signing and output:** key `../module-keys/vault-signing-private.pem`. Output `../nx-test-kit/10-media-info/media-info-1.0.0.nx`.
- **Tests:** test command `./gradlew :app:testDebugUnitTest`.
  - Two failures are known and not ours: `SmbProtocolTest.traversalAndAdsRefused` and `SmbServerGuardTest.packScriptAndArtwork`.
  - Add `'../modules-src/mediainfo/java'` to the test srcDirs in `app/build.gradle`, next to the abrepeat entry.

## Review Focus

1. **The sheet is closed while an SMB read is still running.** The late callback must not touch the dismissed dialog or show anything. Test in Task 3 (`lateResultAfterCloseIgnored`).
2. **A file with only audio, or only subtitles.** There's no Video section and no hardware line, and the summary is "FLAC · Stereo · 44.1 kHz". Test in Task 1 (`audioOnlySummary`).
3. **Codes as libVLC really gives them.** They can be in mixed case or padded with spaces (`"a52 "`, `"VP90"`), and unknown codes appear too. Names must still be right, and an unknown code shows trimmed and uppercased. Test in Task 1 (`codecNamesTolerant`).
4. **Profile −1 or 0 (unknown).** No bit depth is shown, and the hardware check ignores the profile. Tests in Task 1 (`unknownProfileNoDepth`) and Task 2 (`unknownProfileSizeOnly`).
5. **Several audio tracks with no language.** Each one is "Audio 1", "Audio 2" with no empty "·" parts. Test in Task 1 (`audioTracksNumbered`).

---

### Task 1: Media facts (`MediaFacts`)

**Files:**
- Create: `modules-src/mediainfo/java/neel/nex/player/modules/mediainfo/MediaFacts.java`
- Modify: `app/build.gradle` (test srcDir)
- Test: `app/src/test/java/neel/nex/player/modules/mediainfo/MediaFactsTest.java`

**Interfaces:**
- Produces (all `static`, in package-private `final class MediaFacts`):
  - `String codecName(String code)`
  - `String mime(String code)`: the Android video MIME type, or null.
  - `String bitDepth(String code, int profile)`: "10-bit", "8-bit" or null.
  - `int androidProfile(String code, int profile)`: −1 if unknown.
  - `String resLabel(int w, int h)`
  - `String channels(int n)`
  - `String fps(int num, int den)`
  - `String size(long bytes)`
  - `String rate(long bitsPerSec)`
  - `String clock(long ms)`
  - `boolean isMedia(String displayName)`
  - `String summary(ModuleHost.MediaDetails d)`
  - `List<Section> sections(ModuleHost.MediaDetails d)`
  - `String copyText(String name, String summary, String hwLine, List<Section> s)`
  - `final static class Section { final String title; final List<String> lines; }`
- Value tables (from the spec):
  - **Codec names**, matched case-insensitively on the trimmed code:
    - video: `h264`/`avc1` → "H.264", `hevc`/`h265`/`hvc1` → "HEVC", `av01` → "AV1", `vp90`/`vp09` → "VP9", `vp80` → "VP8", `mpgv`/`mp2v` → "MPEG-2", `mp4v` → "MPEG-4", `wmv3` → "WMV9", `wvc1` → "VC-1";
    - audio: `mp4a` → "AAC", `a52`/`ac-3` → "AC-3", `eac3` → "E-AC-3", `dts`/`dtsh` → "DTS", `mlp`/`trhd` → "TrueHD", `flac` → "FLAC", `opus` → "Opus", `vorb` → "Vorbis", `mpga`/`mp3` → "MP3", `alac` → "ALAC", `araw`/`s16l`/`s24l` → "PCM";
    - subtitles: `subt` → "SRT", `ssa`/`ass` → "ASS", `tx3g` → "Timed text", `spu`/`dvds` → "VobSub", `pgs`/`pgss` → "PGS", `webv`/`wvtt` → "WebVTT".
    - Anything else → the trimmed code in upper case.
  - **MIME types:** H.264 `video/avc`, HEVC `video/hevc`, AV1 `video/av01`, VP9 `video/x-vnd.on2.vp9`, VP8 `video/x-vnd.on2.vp8`, MPEG-2 `video/mpeg2`, MPEG-4 `video/mp4v-es`. Anything else → null.
  - **Profiles (libVLC number → bit depth / Android `CodecProfileLevel` value):**
    - HEVC: 1 → 8-bit/1, 2 → 10-bit/2.
    - H.264: 66 → 8-bit/1, 77 → 8-bit/2, 100 → 8-bit/8, 110 → 10-bit/16.
    - VP9: 0 → 8-bit/1, 1 → 8-bit/2, 2 → 10-bit/4, 3 → 10-bit/8.
    - Anything else → null / −1.
  - **Profile names in the Video line:** HEVC 1 "Main", 2 "Main 10"; H.264 66 "Baseline", 77 "Main", 100 "High", 110 "High 10"; VP9 "Profile N".
  - **Resolution label**, from `max(w, h)`: ≥3840 "2160p", ≥2560 "1440p", ≥1920 "1080p", ≥1280 "720p", ≥854 "480p", >0 "SD", 0 → null.
  - **Channels:** 1 "Mono", 2 "Stereo", 6 "5.1", 8 "7.1", n>0 "n ch".
  - **Frame rate:** whole numbers without decimals ("25 fps"), otherwise 3 decimals ("23.976 fps"); den ≤ 0 → null.
  - **Size:** 1024-based, one decimal from KB up ("4.2 GB").
  - **Bitrate:** "640 kb/s" under 1 Mb/s, "4.6 Mb/s" from 1 Mb/s up.
  - **Clock:** `h:mm:ss`, or `m:ss` under an hour.
  - **`MEDIA_EXT`:** mp4 mkv avi mov webm m4v ts m2ts mts wmv flv 3gp mpg mpeg vob ogv mp3 m4a aac flac wav ogg opus wma ac3 eac3 dts mka alac aiff.
  - Text uses `Locale.ROOT`.
- **Summary:**
  - video: `resLabel · codecName[ bitDepth] · channels codecName` (the first audio track);
  - audio-only: `codecName · channels · kHz`.
  - Parts that are unknown are skipped, joined with " · ".
- **Sections**, in order:
  - "File": Format, Size, Length, Bitrate, as "Label value" lines.
  - One "Video": `codec profile · W×H · fps · SAR` (shown only when not 1:1).
  - "Audio N[ · language]" per track: `codec · channels · NN kHz · rate[ · description]`.
  - "Subtitles": one line, `language (codec)` items joined with ", ".
  - Sections with no lines are dropped.

- [ ] **Step 1: Write the failing tests** in `MediaFactsTest`:
  - `codecNamesTolerant`: "hevc"→"HEVC", "a52 "→"AC-3", "VP90"→"VP9", "EAC3"→"E-AC-3", "xyz1 "→"XYZ1".
  - `bitDepthFromProfile`: (hevc,2)→"10-bit", (hevc,1)→"8-bit", (h264,110)→"10-bit", (vp90,2)→"10-bit", (av01,0)→null.
  - `unknownProfileNoDepth`: (hevc,-1)→null and (h264,0)→null.
  - `androidProfileMap`: (hevc,2)→2, (h264,100)→8, (vp90,3)→8, (hevc,-1)→-1.
  - `resolutionLabels`: 1920×800→"1080p", 3840×2160→"2160p", 1280×720→"720p", 640×360→"SD", 0×0→null.
  - `smallFormats`: channels(6)→"5.1"; channels(3)→"3 ch"; fps(24000,1001)→"23.976 fps"; fps(25,1)→"25 fps"; size(4509715660L)→"4.2 GB"; rate(640000)→"640 kb/s"; rate(4600000)→"4.6 Mb/s"; clock(7274000)→"2:01:14".
  - `videoSummary`: mkv, HEVC profile 2 1920×1080 plus E-AC-3 6 ch → "1080p · HEVC 10-bit · 5.1 E-AC-3".
  - `audioOnlySummary`: one FLAC 2 ch 44100 track → "FLAC · Stereo · 44.1 kHz", and no "Video" section.
  - `audioTracksNumbered`: two audio tracks with empty language → section titles "Audio 1", "Audio 2", and no line contains " ·  ·" or ends with " ·".
  - `subtitleLine`: eng SRT plus hin ASS → Subtitles section line "eng (SRT), hin (ASS)".
  - `copyTextHasNoPath`: copyText("Movie.mkv", …) contains "Movie.mkv" and the summary, and contains no "smb://" or "/".
  - `isMediaByExtension`: "a.MKV"→true, "b.flac"→true, "c.pdf"→false, "noext"→false.
- [ ] **Step 2: Run them to watch them fail.** Run `./gradlew :app:testDebugUnitTest --tests "neel.nex.player.modules.mediainfo.*"`. Expected: compile errors, because `MediaFacts` doesn't exist yet.
- [ ] **Step 3: Implement `MediaFacts`** with the tables above, plus the srcDir line.
- [ ] **Step 4: Run them to watch them pass.** Same command. Expected: `MediaFactsTest` passes.
- [ ] **Step 5: Commit** with the message "Media Info module: media facts (names, labels, bit depth, summary, copy text) (+tests)".

### Task 2: Hardware decoding verdict (`HwCheck`, `PhoneDecoders`)

**Files:**
- Create: `modules-src/mediainfo/java/neel/nex/player/modules/mediainfo/HwCheck.java` and `PhoneDecoders.java`
- Test: `app/src/test/java/neel/nex/player/modules/mediainfo/HwCheckTest.java`

**Interfaces:**
- Consumes: `MediaFacts.mime` and `MediaFacts.androidProfile`.
- Produces:
  - `final class HwCheck`:
    - `interface Decoder { String mime(); boolean hardware(); boolean supportsSize(int w, int h); boolean hasProfile(int androidProfile); }`
    - `enum Verdict { HARDWARE, SOFTWARE, UNKNOWN }`
    - `static Verdict verdict(List<Decoder> decoders, String code, int w, int h, int libvlcProfile)`
    - `static String line(Verdict v)`: the exact copy for HARDWARE and SOFTWARE, null for UNKNOWN.
  - `final class PhoneDecoders`: `static List<HwCheck.Decoder> list()`. It wraps `new MediaCodecList(MediaCodecList.REGULAR_CODECS)`:
    - decoders only;
    - `hardware()` is `isHardwareAccelerated()` on API 29+; below that it's true unless the name starts with `OMX.google.` or `c2.android.`;
    - size comes from `getVideoCapabilities().isSizeSupported`;
    - the profile comes from `profileLevels`;
    - any exception → an empty list.
- Rules:
  - The verdict is UNKNOWN when the MIME type is null or w/h ≤ 0.
  - It is HARDWARE when a decoder matches the MIME type, is hardware, supports the size and (only when the profile is known, ≥ 0) has the profile.
  - Otherwise it is SOFTWARE.

- [ ] **Step 1: Write the failing tests** in `HwCheckTest`, using a fake `Decoder` record:
  - `hardwareWhenSupported`
  - `softwareWhenOnlySoftwareDecoder`
  - `softwareWhenTooLarge`: a hardware decoder that refuses 3840×2160.
  - `profileMustMatchWhenKnown`: HEVC Main 10 against a hardware decoder with only profile 1 → SOFTWARE.
  - `unknownProfileSizeOnly`: profile −1 → HARDWARE on size alone.
  - `unknownCodec`: "xyz1" → UNKNOWN.
  - `lineCopy`: the exact strings, and UNKNOWN → null.
- [ ] **Step 2: Run them to watch them fail.** Run the Task 1 command. Expected: compile errors, because `HwCheck` doesn't exist yet.
- [ ] **Step 3: Implement `HwCheck` and `PhoneDecoders`.**
- [ ] **Step 4: Run them to watch them pass.** Same command. Expected: all mediainfo tests pass.
- [ ] **Step 5: Commit** with the message "Media Info module: hardware decoding verdict (+tests)".

### Task 3: Module entry and sheet (`MediaInfoModule`, `InfoSheet`, `MiUi`)

**Files:**
- Create: `modules-src/mediainfo/java/neel/nex/player/modules/mediainfo/MediaInfoModule.java`, `InfoSheet.java` and `MiUi.java`
- Test: `app/src/test/java/neel/nex/player/modules/mediainfo/MediaInfoModuleTest.java` and `MediaInfoGuardTest.java`

**Interfaces:**
- Consumes: Tasks 1–2.
- Produces:
  - `public final class MediaInfoModule implements NexModuleItemActions, NexModulePlayerControls, ModuleHost.PlayerEvents, ModuleHost.PlayerScreenEvents`.
    - Constants: `F_MENU = "menu"`, `F_PLAYER = "player"`, `ACTION = "info"`, `BUTTON = "info"`.
  - The module calls a package-private seam, `interface Sheets { Object open(Activity a, String name); void show(Object sheet, String summary, String hwLine, List<MediaFacts.Section> s); void error(Object sheet, String text, Runnable retry); boolean isOpen(Object sheet); }`.
    - The production implementation is `InfoSheet`.
    - Tests set the static field `MediaInfoModule.sheets` to a recording fake.
  - `MiUi`: the palette helpers, copied from A-B Repeat's `AbUi` (orDefault, dp, alpha, text, card, badge).
- Behaviour:
  - `onItemAction`:
    - If `!isMedia(displayName)`: `sheets.error(open(a, name), "Not a video or audio file", null)`, and there is no read.
    - Otherwise: open the sheet in the "Reading file…" state, then `host.readMediaDetails(a, uri, cb)`.
    - In the callback: if `!sheets.isOpen(sheet)` → return.
    - If there's an error → `sheets.error(sheet, error, retry)`, where retry re-runs the read on the same sheet.
    - Otherwise → `show` with the summary, `HwCheck.line(verdict(PhoneDecoders.list(), …first video track…))` and the sections.
  - `onToolButton(p, "info")`:
    - `d = host.playerMediaDetails(p)`.
    - If d is null → `sheets.error(open(p, title), "Nothing playing", null)`.
    - Otherwise → `show` immediately, using the name from `onPlayerScreenStart`.
  - The hardware list is read once per module load (lazy).
  - `InfoSheet`:
    - a `Dialog` at the bottom, full width, rounded top, `host.palette` colours;
    - the name in bold and the summary in accent;
    - the hardware line (✓ in accent, otherwise secondary);
    - section cards;
    - "Copy" (puts `copyText` on the clipboard, then toasts "Copied") and "Close";
    - a ScrollView capped at 80% of the screen height;
    - a progress bar while reading.
  - Stubs: no drags, `itemMenuLabel` null, removal null/{0,0}. `createScreen` is a placeholder until Task 4 (it returns `AbUi`-style text: "Media Info").

- [ ] **Step 1: Write the failing tests.**
  - `MediaInfoModuleTest` (Proxy fake host, fake `Sheets`):
    - `itemActionRow`: exactly one action, with the values from Global Constraints.
    - `toolButton`: exactly one button, with the values from Global Constraints and `replaces` null.
    - `menuReadsAndShows`: `readMediaDetails` is called with the given uri; on the callback, `show` receives the summary "1080p · HEVC 10-bit · 5.1 E-AC-3".
    - `notMediaNoRead`: "notes.pdf" → error "Not a video or audio file", and `readMediaDetails` is never called.
    - `readErrorOffersRetry`: callback (null, "Can't read this file") → error with a non-null retry, and running the retry calls `readMediaDetails` a second time.
    - `lateResultAfterCloseIgnored`: the fake reports `isOpen` false, then the callback fires → no show and no error.
    - `playerButtonUsesPlayerDetails`: after `onPlayerScreenStart(null, uri, "Movie.mkv")` → `open` is called with the name "Movie.mkv" and `show` is called, with no read.
    - `playerNothingPlaying`: `playerMediaDetails` returns null → error "Nothing playing".
  - `MediaInfoGuardTest`:
    - `importsOnlyContract`
    - `filesUnderChunkLimit`
    - `noPathInSheet`: `InfoSheet.java` never uses the uri; only the name is passed to `open`.
- [ ] **Step 2: Run them to watch them fail.** Run the Task 1 command. Expected: compile errors.
- [ ] **Step 3: Implement `MediaInfoModule`, `InfoSheet` and `MiUi`.**
- [ ] **Step 4: Run them to watch them pass.** Same command. Expected: all mediainfo tests pass.
- [ ] **Step 5: Commit** with the message "Media Info module: entry, ⋮ row and player button, MX-style sheet, copy".

### Task 4: Module screen, artwork, pack script, signed .nx

**Files:**
- Create: `modules-src/mediainfo/java/neel/nex/player/modules/mediainfo/MiScreen.java`, `modules-src/mediainfo/make_art.py` and `tools/pack-mediainfo-nx.sh`
- Modify: `MediaInfoModule.java` (`createScreen` → `MiScreen.create`; refresh on resume and on feature events, as in A-B Repeat)
- Test: add to `MediaInfoGuardTest`

**Interfaces:**
- `MiScreen.create(Activity, ModuleHost) → FrameLayout`, plus `static String status(boolean)`.
- The screen is in the A-B Repeat style and has:
  - the header "Media Info" with the subtitle "Quality and codecs at a glance";
  - a "Where to find it" card ("⋮ on a file → Media info", "Player → Media info button");
  - a "Reading the sheet" card (summary, hardware line);
  - the footnote "HDR and Dolby Vision can't be detected.";
  - a "Switches" card with On/Off badges for "⋮ Media info" and "Player button".
- `make_art.py`: an "i" in a circle, with accent `#2BB3A3`, `TOOL_PX = 96`, `SUPERSAMPLE = 4`. It writes `icon.png` (192), `banner.png` (960×360) and `assets/info.png`.
- The pack script is copied from `tools/pack-abrepeat-nx.sh`, with the Global Constraints manifest and output path.

- [ ] **Step 1: Write the failing tests** in `MediaInfoGuardTest`:
  - `packScriptAndArtwork`: the script contains `"minHost": 78`, `neel.nex.mediainfo`, `--v2`, `"menu"`, `"player"`, `"item-actions"`, `"media-info"`, `"player-events"` and `media-info-1.0.0.nx`; `make_art.py` contains `info.png`, `TOOL_PX = 96` and `SUPERSAMPLE = 4`.
  - `screenUsesPalette`: `MiScreen` calls `host.palette(` and has no `0x` colour literal, and the module calls `MiScreen.create(`.
  - `statusText`: "On"/"Off".
- [ ] **Step 2: Run them to watch them fail.** Run `./gradlew :app:testDebugUnitTest --tests "neel.nex.player.modules.mediainfo.MediaInfoGuardTest"`. Expected: FAIL (missing files).
- [ ] **Step 3: Implement** `MiScreen`, `make_art.py` and the pack script. Render the art into the scratchpad and look at it.
- [ ] **Step 4: Run them to watch them pass**, then pack. Run the guard test (expected: PASS), then `JAVAC="/c/Program Files/Java/jdk-17/bin/javac" TMPDIR=<scratchpad>/packtmp bash tools/pack-mediainfo-nx.sh`. Expected: `OK neel.nex.mediainfo 1.0.0 (signed .nx, contract v1)`.
- [ ] **Step 5: Commit** with the message "Media Info module: module screen, artwork, pack script (official key, signature v2, minHost 78)".
