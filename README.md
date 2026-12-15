<p align="center">
  <img src="docs/app-icon.png" width="128" height="128" alt="NexPlayer icon">
</p>

# NexPlayer

A personal VLC-based video player for Android, made for playing movies
and series from an SMB share.

It finds the server on your Wi-Fi, signs in once, remembers the login
encrypted, and plays everything with real VLC codecs — 1080p series,
4K HDR movies — through a clean, Facebook/Messenger-inspired UI with
White, Dark, Dimm and System themes. It copies fast too: 63–66 MB/s stable both ways
on a Wi-Fi 5 link, with transfers that keep going in the background
even with the screen off.

Package: `neel.nex.player` · Feature branch version: **5.0.22**
(Dec 2026, versionCode 77) · Latest release:
[v5.0.4](https://github.com/BlankNameUser/NexPlayer/releases/tag/v5.0.4).
Pulling the feature branch and building produces the main APK
with the latest features.

The Google TV version lives in the separate [NexPlayerTV](https://github.com/BlankNameUser/NexPlayerTV) repo.

## What's new on the feature branch (5.0.22)

- Modular system: signed `.nx` modules load in a Modules
  section; official modules live in
  [NexPlayerModules](https://github.com/BlankNameUser/NexPlayerModules).
- Private Vault module: biometric-only encrypted files.
- NexPlayer Theme module: neutral theme builder, nothing
  preloaded — wallpaper, icons, colours and glass blur are
  loaded and tuned by the user, with live preview.
- Themed header bars align symmetrically with list cards.

Full history: [CHANGELOG.md](CHANGELOG.md).

## Features

- **SMB, the VLC way** — LAN discovery, share/folder browsing with libVLC,
  the native VLC login dialog, logins sealed with a Keystore AES-256-GCM
  key and stored as JSON, SMB2/3 by default (up to 3.1.1) with a *Prefer
  SMB 1* toggle for old servers.
- **Smart resume** — resumes at the exact second you stopped (unless in
  the last 3 minutes), opens a folder on the next unwatched episode.
  History is capped at 1,000 entries and backed up, so one corrupt history
  can't wipe every resume position.
- **Audio & subtitle memory** — your audio and subtitle picks are
  remembered per file, by track name, so a manual pick (or "Disable
  track") survives reopening. Capped at 1,000 entries, backed up like
  History. Audio picks also carry forward across the whole folder, so
  the next episode plays the same audio without picking again.
- **Resolution badges** — 4K / 1440p / 1080p / 720p / SD by the shorter side,
  from parsed video-track metadata.
- **Copy & delete** — delete files and folders, copy between Internal, SMB
  and OTG in every direction, multi-select with Select all. Copies run on
  the SMBJ engine (16 workers, signing off): 63–66 MB/s stable both ways,
  with jcifs fallback.
- **Background transfers** — a copy keeps going with the screen off or the
  app minimised. Its notification shows the file name, a progress bar, and
  `done of total` in human-sized units, with a Cancel action.
- **All Videos, indexed** — from the MediaStore catalogue, so videos in
  deeper folders show up.
- **VLC-faithful player** — landscape-first, two-column Audio/Subtitles
  panel, aspect, speed, jump to time, sleep timer, lock, repeat, video
  info, double-tap ±10s seek.
- **Audio player** — album art, real quality badges, sleep timer with
  custom minutes, Stop in player and notification; keeps playing with
  the screen off.
- **Favorites** — star any folder to pin it on Home, in the order you
  pinned them.
- **Full Settings** — hardware acceleration (Full by default), audio output,
  preferred audio/subtitle languages, network caching, subtitle size/bold,
  custom libVLC options, dark theme — plus verbose logs, history on/off,
  and show videos in `.nomedia` folders.
- **Seamless UI** — one merged surface in light and dark mode, matching
  status and navigation bars, with a subtle precalculated frosted header.
- **Modules** — optional signed `.nx` modules (Private Vault,
  NexPlayer Theme builder) install from file or the official
  modules repo; the Modules tab toggle stays off until enabled,
  and installed modules survive app updates. Module makers:
  see `MODULE_BOUNDARY.md`, `docs/MODULE_THEMES.md` and the
  [Module Development Kit](https://github.com/BlankNameUser/NexplayerModuleDevelopmentKit).

SMB thumbnails are badges-only: VLC's proper thumbnail API is VLC 4-only
and this engine is VLC 3.0.22.

## Tech

**SMB signing** — each SMB packet can carry a signature proving it
was not altered in transit. Signing costs speed, so three modes:
*Sign On* signs everything, safest and slowest. *Sign Off* signs
nothing, fastest. *Smart Sign* (default) signs browsing, login and
playback, and leaves bulk copy unsigned for full speed.

- Engine: prebuilt libVLC **3.6.5** (`org.videolan.android:libvlc-all:3.6.5`, VLC 3.0.22).
- SMB discovery: JCIFS-ng 2.1.10; browsing is libVLC; copy engine is SMBJ 0.14.0 with jcifs fallback.
- Saved logins: SecretStore (Keystore AES-256-GCM), JSON entries.
- Java · AGP 8.5.2 · compileSdk / targetSdk 34 · minSdk 23.

## Build

Requirements: JDK 17, Android SDK with platform 34 + build-tools 34.0.0,
Gradle 8.14.1.

```bash
./restore-assets.sh   # decodes the binary assets (icons, wrapper jar, module artwork)
./gradlew assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk (main package, latest features)
./gradlew assembleRelease
# APK: app/build/outputs/apk/release/app-release.apk
```

`local.properties` (with `sdk.dir`) is not in the repo — create it or set
`ANDROID_HOME`.

Binary files (launcher/module PNGs, Gradle wrapper jar) are stored base64-encoded
under `binary-assets/` — the GitHub API only carries text — and
`restore-assets.sh` decodes them back.

## Credits

- **[Chitrarthrai](https://github.com/chitrarthrai)** — collaborator since
  Dec 2026. Implemented VideoIndex, SecretStore, NexLog, the added
  settings, the security review (`docs/SECURITY_REVIEW_3.4.md`) and its
  fixes (copy path-traversal checks, no plain-text SMB passwords, hashed
  password fingerprint, `vlc.log` cleanup, private APK staging, no symlink
  following), the JSON saved-server store + migration, and the 4.1
  interface: Home, bottom navigation, folder screens with item menu,
  sorting and filters, copy progress sheet, player and audio player
  redesign, White/Dark/Dimm/System themes. Later fixes and polish build
  on that base.

Built on [VideoLAN](https://www.videolan.org/)'s libVLC and the VLC for Android
open-source project.

## License

GPLv2 — see `LICENSE`.
