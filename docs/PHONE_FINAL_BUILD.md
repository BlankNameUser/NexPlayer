# NexPlayer v1.0 — FINAL phone release (2026-12-07)

The final PHONE build, built from the **v17 phone version** — not from the
v1.0 tree. The author said the v1.0 phone release "isn't good for phone" and
the v17 phone build is the good one, so this build takes v17 as its base
and adds only the two things he asked for: Streams deleted, and VLC's
decoding bits. Nothing else from the v1.0 tree was carried over (in
particular, NONE of the v1.0 TV-final optimizations were applied).

- **APK:** `~/workspace/android/tv-vlc/nexplayer-1.0-phone-final-release.apk`
  — 48,920,722 bytes (~46.7 MB), release-signed, version **1.0**,
  versionCode **8**, SHA-256
  `6779d8fc5728b9dc45f8a44c2126ce2df7a4f0b38d330729433aef44539d07c7`
- **Build log:** `~/workspace/android/tv-vlc/build-phone-final.log`
  (BUILD SUCCESSFUL in 40 s, 0 `error:` lines)
- **Working copy:** `~/workspace/android/tv-vlc/phone-final/` — a copy of
  the v17 backup (`~/workspace/android/tv-vlc/github-backup/nexplayer/`,
  the exact tree pushed to BlankNameUser/NexPlayer, commit 2f6108ae),
  with its `restore-assets.sh` run to decode the binary assets
  (launcher icons + gradle-wrapper.jar). The backup dir was NOT
  modified (StreamsActivity.java still there, versionCode still 1).
  The v1.0 tree (`~/workspace/android/tv-vlc/nexplayer/`) was NOT used
  as the base and was NOT modified.
- **Baseline check:** the untouched v17 copy was built first
  (`assembleDebug`, BUILD SUCCESSFUL in 40 s) before any change.
- Not tested on a real phone — no device on this VM. Testing is done on
  his phone.

## 1. Streams deleted (same as tv5 Follow-up 8 for TV)

the author, 7 Dec 2026: "delete that totally, it doesn't work, nor i need
either." Applied to the phone Home, mirroring exactly what v1.0 did
for the shared Home:

- `HomeActivity.java`: the `btnStreams` click listener (which started
  `StreamsActivity`) is gone, replaced by a comment recording the
  deletion. The header comment no longer lists Streams.
- `res/layout/activity_home.xml`: the Streams card (`btnStreams`,
  118 dp, `ic_stream` icon, `browse_streams` / `browse_streams_sub`
  labels) is deleted; Add server now sits in its old slot (row 2,
  column 0, end margin 6 dp, no start margin), so the grid reflows
  with no empty gap. The layout header comment no longer lists Streams.
- Deleted files: `StreamsActivity.java`, `res/layout/activity_streams.xml`,
  `res/drawable/ic_stream.xml`.
- `AndroidManifest.xml`: the `StreamsActivity` entry is removed.
- `res/values/strings.xml`: the 5 Streams strings are deleted
  (`browse_streams`, `browse_streams_sub`, `streams_title`,
  `streams_hint`, `streams_play`); the two prose strings that mentioned
  streams are updated (`welcome_sub`: "from your phone or your
  network"; `all_set_sub`: "play network media").
- Verification: grep over the whole `phone-final` tree finds
  `StreamsActivity` only in the explanatory comment in
  `HomeActivity.java` (a comment does not compile); dex strings in
  the built APK: **0 `StreamsActivity`**. There is no route to a
  stream URL anywhere in the app now. This supersedes the spec's old
  "keep Streams" line, same as for TV.

## 2. VLC decoding bits (exactly the TV-final Task A, playback only)

Reference: `~/workspace/android/vlc-android/application/resources/src/main/java/org/videolan/resources/VLCOptions.kt`
(`libOptions`, `setMediaOptions()`, `getDeblocking()`), engine
`org.videolan.android:libvlc-all:3.6.5` (VLC 3.0.22 core). Ported
into the v17 `PlayerActivity.java` (the TV-only diffs in the v1.0
`PlayerActivity` — `TvUtil` gating, D-pad dispatch, seek-chip label —
were NOT ported; this tree has no TV code):

1. `--avcodec-skiploopfilter <N>` — VLC's exact form (option + separate
   value argument). N comes from `deblockingValue()`, a port of VLC's
   `getDeblocking()`: ARMv6/MIPS -> 4; >2 cores AND (max freq >= 1200 MHz
   OR BogoMIPS >= 1200) -> 1; anything else or unreadable specs -> 3
   (VLC's else branch, also the fallback on any read failure).
2. `--avcodec-skip-frame 0` and `--avcodec-skip-idct 0` — frame skip
   stays OFF, VLC's default when its frame-skip pref is off.
3. `--audio-time-stretch` and `--audio-resampler soxr` — VLC's forms.
4. Per-media hardware decoding in `startPlayback()`, exactly like
   VLC's `setMediaOptions()`: Full/Decoding ->
   `media.setHWDecoderEnabled(true, true)`; Disabled ->
   `(false, false)`; "auto" -> NO call (VLC leaves the defaults).
   Decoding-only also adds VLC's exact media options
   `:no-mediacodec-dr` and `:no-omxil-dr`. IN ADDITION to the global
   `--avcodec-hw=any`, not a replacement — VLC passes both.

All new options were verified REGISTERED in this AAR before adding
(the v8 lesson — a malformed option makes libvlc_new return NULL),
independently re-checked for this build (not just copied from
FINAL_BUILD.md): option names occur in the arm64-v8a `libvlc.so`
from the libvlc-all 3.6.5 AAR: `avcodec-skiploopfilter` x1,
`avcodec-skip-frame` x1, `avcodec-skip-idct` x1,
`audio-time-stretch` x1, `audio-resampler` x2, `soxr` present
(73 refs), `mediacodec-dr` x1, `omxil-dr` x1; and
`Media.setHWDecoderEnabled(boolean, boolean)` exists in the AAR's
`classes.jar` (verified with the JDK's `javap`). Nothing was left
out for lack of registration.

KEPT exactly as v17: `--avcodec-hw=any` (Full default),
`--aout=audiotrack` default with OpenSL ES selectable,
`--network-caching` min 5000 + `--file-caching=3000` (deliberate SMB
tuning for the router's bursty USB reads — NOT dropped to VLC's
lower default), `--no-video-title-show`, `--freetype-rel-fontsize`
in VLC's exact forms (16/19/13) + bare `--freetype-bold`, SMB
options as-is. The v9 full -> minimal fallback is unchanged, and
the minimal set deliberately does NOT contain the new options — if
the full set is ever rejected, the retry is the proven v7 set.

NOT added (per brief, and per the standing no-video-filters rule):
`--video-filter`, hqdn3d, postproc, any DNR/MPEG NR, forced
deinterlace, `--vout` override, Chromecast sout options, HRTF,
replay gain, soundfont, preferred-resolution,
`--audiotrack-session-id`, `--subsdec-encoding`, `--stats`, the full
freetype colour/outline/shadow set.

## 3. Deliberately left as v17 (nothing else changed)

- The precalculated frosted blur header (phone-only, `header_frost`)
  is kept — dex check confirms it is present (1 ref), as in v17.
- The nav-bar fix (bars match the page, light/dark) is kept.
- Home cards: Favorite first, All Videos second, both 118 dp.
- SMB core (v14 ParseNetwork|DoInteract flow), saved login, auto
  sign-in prompt, star pop + toast, min-side resolution badges
  (DO NOT touch the min-side rule), badges-only over SMB (no
  thumbnails — stock VLC 3.x parity), player behaviour, themes.
- The TV-final optimizations were NOT applied, per brief:
  HistoryStore JSON cache, ThumbnailLoader no-repeat-parse,
  MediaAdapter bind allocations, SMB scan pool 48 -> 16, dead
  resources (the v17 tree still has `btn_player_pill`,
  `ic_chevron`, `ic_close`, `thumb_placeholder` and the 12 strings
  the v1.0 build removed). If any of these is wanted on the phone,
  that is a separate proposal, not part of this build.
- The only files that differ between the v17 backup and this working
  copy (java): `HomeActivity.java` (Streams listener removed) and
  `PlayerActivity.java` (decoding bits) — plus `app/build.gradle`
  (version + signing), `AndroidManifest.xml` (Streams entry),
  `res/layout/activity_home.xml` (Streams card), `res/values/strings.xml`
  (5 Streams strings + 2 prose strings), and the 3 deleted files.

## 4. Release signing (Task C)

- Signed with the EXISTING release keystore
  `~/workspace/android/tv-vlc/release.keystore` (PKCS12, alias
  `nexplayer`, RSA 4096, self-signed, valid 2026-12-06 to
  2054-04-23) — the SAME key as the TV v1.0 release. NO new key
  was created. Passwords ONLY in
  `~/workspace/android/tv-vlc/release-signing.properties` (mode
  600, outside the source tree). No password appears in this file,
  the spec, any log, or any report.
- Signing config added to `phone-final/app/build.gradle`
  (flavor-agnostic, reads the local properties file; the build stays
  unsigned rather than failing if the file is absent).
  `minifyEnabled false` + `shrinkResources false` set explicitly in
  the release build type (same reason as v1.0: the libvlc AAR ships
  no consumer ProGuard rules; R8 could strip JNI-bound methods).
- Certificate fingerprints (the key itself, not the passwords) —
  MUST match the TV v1.0 release:
  - SHA-256: `24:65:93:78:64:64:10:61:6E:A6:37:00:69:95:A7:30:D6:18:E0:B3:87:91:18:3B:38:75:28:3A:56:BB:8F:DA`
  - SHA-1: `6F:40:58:A3:92:86:D2:75:32:73:B2:E1:77:3D:4A:B6:FD:6E:11:92`
  - DN: `CN=NexPlayer, O=NexPlayer, C=BD`
- KEEP THIS KEYSTORE SAFE — every future update must use THIS key
  or Android refuses to install over v1.0 (different signature =
  different app); if lost, the only recovery is uninstall +
  reinstall under a new key.

## 5. Version

- versionName `1.0`, versionCode **8** (`phone-final/app/build.gradle`
  defaultConfig). 8 > 7 (the v1.0 phone release) and > 1 (v17), so it
  updates over both — same release key, so it installs OVER the
  v1.0 phone release. It does NOT install over the debug v17
  (different signature) — uninstall the debug v17 first if that is
  what is installed (saved logins / favorites / history live in app
  data and are lost on uninstall; the SMB server is unaffected —
  sign in again once).
- Note on the build task: the v17 tree has no product flavors, so
  the release task is `./gradlew assembleRelease` (there is no
  `assemblePhoneRelease` task in this tree). The deliverable is the
  copied `app-release.apk`, renamed to
  `nexplayer-1.0-phone-final-release.apk`. The v1.0 phone release
  APK (`nexplayer-1.0-phone-release.apk`) was NOT overwritten.

## Verification (all done on the built release APK)

- `apksigner verify` passes: v1 (JAR) true, v2 true, 1 signer, DN
  `CN=NexPlayer, O=NexPlayer, C=BD`, cert SHA-256
  `24659378646410616ea637006995a730d618e0b38791183b3875283a56bb8fda`
  — the release key, NOT Android Debug. (v3/v3.1/v4 false is normal
  for this build; v1+v2 verified.)
- aapt2: package `neel.nex.player`, versionCode 8, versionName
  `1.0`, minSdk 21, targetSdk 34; `launchable-activity:
  neel.nex.player.MainActivity` only — NO leanback launcher in the
  phone build.
- Dex strings: 0 `StreamsActivity`, 0 `SmbThumbnailer`, 0
  `TvHomeActivity`, 0 `RenderScript`/`BlurView`/`RenderEffect`;
  `header_frost` 1 (the phone-only frost, expected);
  `setHWDecoderEnabled` 2, `deblockingValue` 1,
  `avcodec-skiploopfilter` 1, `avcodec-skip-frame` 1,
  `audio-time-stretch` 1, `audio-resampler` 1,
  `:no-mediacodec-dr` 1, `:no-omxil-dr` 1.
- Shipped files untouched (SHA-256 before and after):
  `nexplayer-v17-phone-debug.apk` `71186e96…`,
  `nexplayer-1.0-tv-release.apk` `8e381c55…`,
  `nexplayer-1.0-phone-release.apk` `c30eba4e…`.
  The v17 backup dir is untouched (StreamsActivity.java still there,
  versionCode still 1). The v1.0 tree (`nexplayer/`) was not modified.
- Nothing pushed to GitHub.

## Test checklist (phone)

Install with `adb install -r nexplayer-1.0-phone-final-release.apk`
(or sideload). NOTE: installs OVER the v1.0 phone release (same key,
versionCode 8 > 7). If the debug v17 is installed instead, UNINSTALL
it first (signature change), then install — saved login / favorites /
history will be lost on uninstall; sign in to the SMB server again
once. Play Protect may show its "App scan recommended" prompt once
for the new key — tap "Scan app", or install via ADB to skip it.
Then: (1) Home has NO Streams card (Favorite, All Videos, Internal
memory, Local Network, Add server, Settings, About only); (2) SMB
browsing, saved login, auto sign-in prompt, CONTINUE -> Home all
still work; (3) playback smooth, subtitles/audio panels, aspect;
(4) frosted header + nav bars exactly as in v17 (bottom bar matches
the page in light and dark, never a black strip); (5) Favorite +
All Videos cards equal height, star pop + "Added to favorites" /
"Removed from favorites" toast; (6) resolution badges still correct
(min-side rule — 1440x1080 shows 1080p).
