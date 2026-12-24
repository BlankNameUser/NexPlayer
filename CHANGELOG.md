# NexPlayer changelog (phone)

## 6.0.4 — 24 Dec 2026 (versionCode 109)

APK: `nexplayer-v6.0.4-release.apk` — 47,622,098 bytes,
SHA-256 `35a4412806c23dc5c482604c0b9bc9454bcb91ef07399c4a1cc88b18aba8a397`.

Massive release covering everything since 5.0.4.

## Contributors

- [Chitrarthrai](https://github.com/chitrarthrai) — 4.1 interface and
  earlier core work [kept]; the 5.1–5.3 module platform, official
  modules, security/VAPT set and SMB fixes [added/modified/fixed].
- Later work on that base: Modules UI refinement, Cast, stability and
  polish through 6.0.4 [added/modified/fixed/removed].

## 5.0.4 base [kept]

- Paused seek forward/backward no longer kills audio. [fixed, kept]
- Rapid paused seeks keep sound after Play. [fixed, kept]
- Resume re-asserts volume and audio track. [fixed, kept]
- OpenSL ES is the default audio output. [modified, kept]
- Saved audio output choice is still respected. [kept]
- Subtitles stay inside the screen during Fill. [fixed, kept]
- Subtitles stay screen-sized while pinch zooming/panning. [fixed, kept]
- Skip, hardware acceleration, subtitle size/orientation options
  selectable again and persist. [fixed, kept]
- SMB signing selector: Sign Off, Sign On, Smart Sign. [added, kept]
- Smart Sign default: browse/playback signed, copy fast. [kept]
- Home-network gate before saved credentials are sent. [added, kept]
- Pinch zoom 1–3x with two-finger placement. [added, kept]
- Fit, Fill and 16:9 apply during playback, VLC system. [kept]
- Lock icon auto-hides, tap re-shows it. [added, kept]
- Save debug log to Downloads, dated file name. [added, kept]
- Custom SMB options warning shown before use. [added, kept]
- Update APK package and signer verification. [added, kept]
- Open-with trampoline strips credentials first. [added, kept]
- SMB1 toggle truth for browse, playback and copy. [fixed, kept]
- Playback error never retries SMB1 when toggle off. [fixed, kept]
- Copy path traversal and containment blocked. [fixed, kept]
- Diagnostics private and redacted, no credentials. [fixed, kept]
- Debug log redacts every credential form. [fixed, kept]
- SecretStore has no plain-text fallback. [fixed, kept]
- Backup excludes logins, keystore, prefs, diagnostics. [fixed, kept]
- Single-finger drag never seeks or moves video. [fixed, kept]
- Two-finger zoom keeps picture inside the screen. [fixed, kept]
- Advanced settings ripple clipped to rounded shape. [fixed, kept]
- Placeholder, migration and forget-wipe hardened. [fixed, kept]
- Hidden-folder privacy and thumbnail keys hardened. [fixed, kept]
- Symlink, bidi, clipboard and JSON caps hardened. [fixed, kept]
- Permissions and NetBIOS handling hardened. [fixed, kept]
- Player activities unexported behind the trampoline. [modified, kept]
- Update install re-verifies the APK at tap. [modified, kept]
- Signing policy applied per operation type. [modified, kept]
- Single-finger pan removed completely. [removed, kept]
- History toggle off hides Continue watching, saving continues. [fixed, kept]
- Audio/Subtitles panel: every track row visible again. [fixed, kept]
- History saving hardened: finish, stale-save, unknown duration. [fixed, kept]
- Red update dot on the About row too. [fixed, kept]
- Update dialog: cross to cancel, Release Page, Install now. [fixed, kept]
- Keep hidden folders private: no history, no list entries. [added, kept]
- Update downloader with progress, manual install. [added, kept]
- Daily update check, red dot when an update exists. [added, kept]
- Code split into small chunks, dead code removed. [improved, kept]

## 5.1.0 — module platform [newly introduced]

- Modules tab: add signed `.nx` modules from **+** or by opening the file. [newly introduced]
- Official modules: Vault, NexPlayer Theme, Player Controls, Subtitles, Updates. [newly introduced]
- Each module feature has its own on/off switch. [added]
- Modules can add player buttons, swipes and subtitle panel rows. [added]
- Red dot on the Modules tab when a module needs attention. [added]
- Module signature v2: every file inside a module is checked. [newly introduced]
- Update checking moved to the Updates module. [modified]
- About opens the Updates module, or GitHub without it. [modified]
- Phone lock button now comes from Player Controls. [modified]
- Online subtitle download moved to the Subtitles module. [modified]
- One-time note explains the move after upgrading. [added]
- Android 7.0 or newer required (minSdk 24). [modified]
- Release build minified with resource shrinking; debugging off. [fixed]
- Release trusts only system certificates. [fixed]
- App backup turned off; cleartext traffic off. [fixed]
- Login screens hidden from screenshots and recents. [fixed]
- Module files checked for shape before loading. [fixed]
- Bouncy Castle updated to 1.87. [improved]
- VAPT hardening set: signature v2/v3, v1 off, log stripping. [newly introduced]

## 5.2.0 — more modules, richer contract

- New official modules: Skip Intro, A-B Repeat and Media Info. [newly introduced]
- Modules can add rows, with own icons, to file/folder ⋮ menus incl. SMB. [added]
- Modules can read file details with permission `media-info`. [added]
- Modules can be told when playback reaches a point (exact loops). [added]
- Modules can pause, play and step one frame forward/back. [added]
- Modules can add a Details section and take over Video information. [added]
- Every module's ⋮ menu entry now shows, not only the first. [modified]

## 5.3.0 — DLNA and SMB fixes

- DLNA servers can appear in Network through a module (`lan-media`). [newly introduced]
- New official module: DLNA — media servers on Wi-Fi show in Network. [newly introduced]
- DLNA browsing is read-only, in the app's own browser. [added]
- SMB sign-in has a **Remember password** box. [added]
- Unticked Remember password keeps it only until the app closes. [added]
- Up next now finds the next episode in a DLNA folder. [fixed]
- SMB servers added by computer name now browse and play. [fixed]
- SMB logins with an email username now browse and play. [fixed]

## 5.3.1–5.3.3 — Modules UI refinement

- Modules page rebuilt: plain rows, hairline dividers, no cards. [modified]
- Identity lives in a small theme-tinted icon tile; no rainbow banners. [modified]
- One accent only; existing theme tokens, all themes automatic. [improved]
- Rows show tile, name, one-line description, version, chevron. [modified]
- Shorter module descriptions for a calmer list. [improved]
- Detail page: one primary Open/Install button, real toggles only. [modified]
- Delete lives inside the module detail page, in red. [modified]
- Labelled **Install module** and **Visit repo** actions. [improved]
- Letter-glyph tiles replaced with minimal line icons. [modified]
- Module tile icons live inside each signed `.nx` as alpha masks. [newly introduced]
- Host only loads and tints module icons; generic fallback only. [modified]
- Rainbow per-module accents removed from manifests. [removed]
- V1-signed modules eliminated; only v2 signatures remain. [removed]
- Startup no-sound fix ported: volume 0 never captured at start. [fixed]
- Volume re-asserted at first Playing unless audio is remembered off. [fixed]
- Repository links updated to the current account name. [modified]

## 5.4.0–5.4.16 — Cast, built the VLC way [newly introduced]

- Cast module support: send video to a Chromecast / built-in TV cast. [newly introduced]
- Final engine is libVLC's own renderer + sout conversion, as in VLC. [newly introduced]
- Unsupported codecs/containers convert on the phone while casting. [added]
- All Cast code lives in the host APK, disabled until the module enables it. [modified]
- Cast module is a thin enabler; removing it stops casting. [modified]
- Displays dialog lists cast devices; tap to connect. [added]
- Connected toast names the device, like VLC. [added]
- Disconnect from the Displays dialog. [added]
- Select a device, then play any file normally to cast it. [added]
- Cast icon beside Refresh on Home. [added]
- SMB files cast with the saved login, no re-typing. [added]
- Local, SMB, DLNA and stream sources route to the cast device. [added]
- Content URIs resolve to a real path or a named cache copy. [fixed]
- Real file name shown on the TV, never a raw descriptor path. [fixed]
- Subtitle sidecars are picked up beside the video file. [added]
- Shared single LibVLC instance for browse, DLNA and Cast. [improved]
- Hardware decoding follows the VLC automatic model while casting. [fixed]
- Renderer item retained/released exactly like VLC. [fixed]
- Selection survives discovery refresh; no silent local fallback. [fixed]
- Load failure shows an error panel with Retry, never silent. [fixed]
- Multicast lock held during discovery. [fixed]
- SMB hostnames resolved before casting. [fixed]
- Infinite state-broadcast recursion crash fixed (broadcast gate). [fixed]
- Re-entrant broadcasts are queued, latest snapshot wins. [fixed]
- Identical consecutive state snapshots are de-duplicated. [improved]
- Module contract interfaces kept unrenamed under R8/minify. [fixed]
- Diagnostics stage log persisted across sessions. [added]
- Uncaught-error stack persisted for diagnosis. [added]
- Custom cast protocol experiment removed completely. [removed]
- Raw Cast sender experiment removed completely. [removed]
- Google Cast SDK route removed; no Play Services dependency. [removed]
- Hand-rolled conversion/remux/server code removed. [removed]
- Pick-a-file cast flow removed; normal playback casts. [removed]

## 5.4.17–5.4.21 — Cast stability and polish

- Portrait cast controller, simple and professional, VLC-like. [newly introduced]
- Artwork, title and cast icon on the controller. [added]
- Real played / total / remaining time, synced live. [fixed]
- Working pause, seek and ±10s controls. [fixed]
- Fake volume slider removed everywhere; no non-working controls. [removed]
- Screen goes black when idle; playback continues, tap wakes. [added]
- Media notification: artwork, title, playing-on device name. [newly introduced]
- Notification pause/play, seek bar, ±10s and Output picker. [added]
- Tapping the notification reopens the controller. [added]
- Cast icon on every page header, neighbours adjust. [added]
- Cast icon back on the player UI. [added]
- **Send to TV** back in the file menu. [added]
- Resume position saved during casting. [added]
- Audio track picker while casting. [added]
- Subtitles honestly reported as not yet supported while casting. [added]
- Connected icon: same shape, gray to accent tint, fade animation. [improved]
- Notification seek no longer blacks out the TV picture. [fixed]
- Seek works while buffering; seekable state honoured like VLC. [fixed]
- Position/duration from playback events, extrapolated between them. [fixed]
- Information panel: format, codec, resolution, fps, bitrates. [added]
- Resolution line shows dimensions plus class, e.g. 1080p / 4K. [added]
- Sending speed in bit units: b/s, Kb/s, Mb/s, refreshed every 2s. [added]
- Codec names cleaned to standard forms, e.g. H.264 (AVC), AAC. [improved]
- Controller seek bar removed; notification seek bar remains. [removed]
- Status and navigation bars stay visible on the controller. [fixed]
- Bars are seamless edge-to-edge with the controller surface. [improved]
- Controller page fits one screen; it does not scroll. [improved]
- **Open controller** in the Displays popup, no playback restart. [added]
- Reopening the casting file returns to the controller. [fixed]
- Seek buttons show 10s replay arrows like the local player. [improved]
- Hold a seek button for continuous 10s steps until release. [added]
- Play/pause works on controller and notification, icons synced. [fixed]
- Unknown information rows are omitted, never shown as missing. [improved]
- Overall bitrate and file size rows removed from Information. [removed]

## 6.0.0–6.0.4 — major version, final polish

- Host version moves to the 6.0 line; Cast module to 3.0. [modified]
- All earlier official modules keep working on 6.0, no reinstall. [kept]
- Module contract unchanged across the major version. [kept]
- VAPT set kept and improved: minify, shrink, v2/v3 signing. [enhanced]
- Contract reflection attributes kept for module class loading. [improved]
- Dead code and unnecessary lines cleared. [removed]
- Play/pause fires on touch-down: pause lands instantly. [enhanced]
- Play/pause icon change animated: fade out, swap, fade in. [enhanced]
- Button dips and springs back on tap. [enhanced]
- First tap animates too; icons preloaded, animator warmed. [fixed]
- Live state renderer: one snapshot drives every icon. [newly introduced]
- Pausing from the notification updates the controller icon. [fixed]
- Pausing on the controller updates the notification icon. [fixed]
- Stale buffering/playing events can no longer flip state back. [fixed]
- Rapid play/pause toggles never show a stale icon. [fixed]
- Reopening while paused shows the play icon correctly. [fixed]
- Idle black screen timing settled at 8 seconds. [modified]
- Play button edge seamlessly rounded at every scale. [fixed]
- Button draws its own anti-aliased circle; no square layer. [improved]
- Ripple and focus highlight clipped inside the circle. [fixed]
- Bottom pill tab animation consistent on every tab. [fixed]
- Hidden-tab configurations animate the same distance/speed. [fixed]
- Home/Modules/Settings tabs no longer teleport or glitch. [fixed]
- Verbose logging actually creates the log file when enabled. [fixed]
- Save/Share log exports one redacted bundle incl. cast logs. [fixed]
- Casting opens the portrait controller directly. [enhanced]
- No landscape flash before the cast controller appears. [fixed]
- Local playback orientation still follows Settings. [kept]
- Fit/Fill/16:9 aspect handling follows VLC, unchanged. [kept]
- Smart resume, next episode and history behaviour unchanged. [kept]
- SMB discovery, saved login and signing modes unchanged. [kept]

## Notes

- Installs over 5.0.4 and later release builds, data preserved.
- Modules are released separately; existing modules keep working.
- Cast needs the Cast module installed and enabled.
- Subtitles are not yet supported while casting.
- Conversion while casting can be slow on very large files.

## 5.4.1 — 23 Dec 2026 (versionCode 84)

APK: `nexplayer-v5.4.1-release.apk` — 49,334,222 bytes,
SHA-256 `5097e49e88cc60f71772fcd673d0143522765701f07164c90bcb3e4999263c04`.

### Fixed
- Cast loads are single-flight in the host bridge: duplicate loads are dropped, a different load queues, and play/pause/seek/volume queue until the receiver reports buffering/playing/paused instead of racing the load. Cast failures now carry the receiver MediaError type/reason/detailed code. Cast module 2.1.3 mirrors the guard and re-loads on Play after a failed cast.

## 5.4.0 — 23 Dec 2026 (versionCode 83)

APK: `nexplayer-v5.4.0-release.apk` — 49,333,210 bytes,
SHA-256 `2c76dff683c1aa1dab01ce9369bc96fcebd1629c082f0b640fda6e0c0e01f26c`.

### Added
- Official Google Cast sender in the host (permission `cast`): modules can find Cast receivers, connect, load media and remote-control the TV through the host bridge. Cast 2.1.0 uses it; the hand-rolled Cast sender is removed.

### Fixed
- Opening or leaving a module page no longer double-draws the old and new screens during the transition.

## 5.3.0 — 21 Dec 2026 (versionCode 79)

APK: `nexplayer-v5.3.0-release.apk` — 45,610,042 bytes,
SHA-256 `9aed108973013274270fee15df19b875b32e77943b6744dd239bfc5ef100d929`.

### Added
- DLNA servers can appear in Network through a module (permission `lan-media`); browsed read-only in the app's own browser.
- New official module: DLNA. Media servers on your Wi-Fi (Jellyfin, Plex, a NAS, a TV or a PC) show in Network by themselves; tap to browse and play.

- SMB sign-in has a **Remember password** box. Untick it to keep the password only until the app closes.

### Fixed
- Up next now finds the next episode in a DLNA folder.
- SMB servers added by Windows computer name (not IP) now browse and play.
- SMB logins with an email address as the username now browse and play.

## 5.2.0 — 20 Dec 2026 (versionCode 78)

APK: `nexplayer-v5.2.0-release.apk` — 45,599,542 bytes,
SHA-256 `1ed54167c1c8a98d12411991ba0929642f72768a56b13b023d5ec931e454ee73`.

### Added
- New official modules: Skip Intro, A-B Repeat and Media Info.
- Get them from [NexPlayerModules](https://github.com/Chitrarthrai/NexPlayerModules).
- Modules can add rows, each with its own icon, to the ⋮ menu of files and folders, including SMB.
- Modules can read a file's details (tracks, codecs, resolution, bitrate) with permission `media-info`.
- Modules can ask to be told when playback reaches a point (for exact loops).
- Modules can pause, play and step one frame forward or back.
- Modules can add their own part to a file's Details screen and take over the player's Video information (permission `media-info`).

### Modified
- Every module's ⋮ menu entry now shows, not only the first one.

## 5.1.0 — 19 Dec 2026 (versionCode 77)

APK: `nexplayer-v5.1.0-release.apk` — 45,592,182 bytes,
SHA-256 `4cbc7d16219d5e90957601dacfad1831f2897102c3d3cb246de4048ae1eaa8c0`.

### Added
- Modules tab: add signed `.nx` modules from **+** or by opening the file.
- Official modules: Vault, NexPlayer Theme, Player Controls, Subtitles, Updates.
- Get them from [NexPlayerModules](https://github.com/Chitrarthrai/NexPlayerModules).
- Each module feature has its own on/off switch.
- Modules can add player buttons, swipes and subtitle panel rows.
- Red dot on the Modules tab when a module needs you.
- Module signature v2: every file inside a module is checked.

### Modified
- Update checking moved to the Updates module.
- About opens the Updates module, or GitHub without it.
- Phone lock button now comes from Player Controls. TV unchanged.
- Online subtitle download moved to the Subtitles module.
- One-time note explains the move after upgrading.
- Android 7.0 or newer required.
- Replaces the unreleased 5.0.22 build.

### Fixed
- Release build minified; debugging off.
- Release trusts only system certificates.
- App backup turned off.
- Login screens hidden from screenshots and recents.
- Module files checked for shape before loading.
- Bouncy Castle updated to 1.87.

### Contributors
- [Chitrarthrai](https://github.com/chitrarthrai) — 4.1 interface and earlier core work [kept].
- Modules host, modules, security set and polish on that base [added/modified/fixed].

## 5.0.4 — 13 Dec 2026 (versionCode 59)

APK: `nexplayer-v5.0.4-release.apk` — 50,515,255 bytes,
SHA-256 `99a6026d6df16dbda066080a4a95c35af110f18cd9987f7f41f0047c4678b2c1`.

### Fixed
- Paused seek forward/backward no longer kills audio.
- Rapid paused seeks keep sound after Play.
- Resume re-asserts volume and audio track.

### Modified
- OpenSL ES is now the default audio output.
- Saved audio output choice is still respected.

### Contributors
- [Chitrarthrai](https://github.com/chitrarthrai) — 4.1 interface and earlier core work [kept].
- Fixes and polish on that base [modified/fixed].

## 5.0.3 — 13 Dec 2026 (versionCode 58)

APK: `nexplayer-v5.0.3-release.apk` — 50,515,079 bytes,
SHA-256 `ccd2fd1f4cad215ebb9e70baba9060061ce60df4e356b4ed96583ef76f7f1392`.

### Fixed
- Subtitles stay inside the screen during Fill.
- Subtitles stay screen-sized while pinch zooming.
- Subtitles stay put while two-finger panning.
- Skip Forward/Back options selectable again.
- Hardware acceleration options selectable again.
- Subtitle size and orientation options selectable.
- Selected choices persist after reopening.

### Contributors
- [Chitrarthrai](https://github.com/chitrarthrai) — 4.1 interface and earlier core work [kept].
- Fixes and polish on that base [modified/fixed].

## 5.0.2 — 13 Dec 2026 (versionCode 57)

APK: `nexplayer-v5.0.2-release.apk` — 50,514,774 bytes,
SHA-256 `8586c7815b5ebb41d148729f867663b9c6de09d7706e0c14d2ec28b303bd2e6e`.

### Added
- SMB signing selector: Sign Off, Sign On, Smart Sign.
- Smart Sign default: browse and playback signed, copy fast.
- Home-network gate before saved credentials are sent.
- Pinch zoom 1-3x with two-finger placement.
- Fit, Fill and 16:9 apply during playback.
- Lock icon auto-hides, tap re-shows it.
- Save debug log to Downloads, dated file name.
- Custom SMB options warning shown before use.
- Update APK package and signer verification.
- Open-with trampoline strips credentials first.

### Fixed
- SMB1 toggle truth for browse, playback and copy.
- Playback error never retries SMB1 when toggle off.
- Copy path traversal and containment blocked.
- Diagnostics private and redacted, no credentials.
- Debug log redacts every credential form.
- SecretStore has no plain-text fallback.
- Backup excludes logins, keystore, prefs, diagnostics.
- Subtitles stay screen-sized while zoomed.
- Single-finger drag never seeks or moves video.
- Two-finger zoom keeps picture inside the screen.
- Advanced settings ripple clipped to rounded shape.
- Placeholder, migration and forget-wipe hardened.
- Hidden-folder privacy and thumbnail keys hardened.
- Symlink, bidi, clipboard and JSON caps hardened.
- Permissions and NetBIOS handling hardened.

### Modified
- Player activities unexported behind the trampoline.
- Update install re-verifies the APK at tap.
- Signing policy applied per operation type.

### Removed
- Single-finger pan removed completely.

### Contributors
- [Chitrarthrai](https://github.com/chitrarthrai) — 4.1 interface and earlier core work [kept].
- Security set, fixes and polish on that base [modified/fixed].

## 4.5.6 — 12 Dec 2026 (versionCode 54)

APK: `nexplayer-4.5.6-phone-release.apk` — 50,496,027 bytes,
SHA-256 `d38ea1453834a474a9fc3cac8f19e52c3fc693ad2172016ffe358f24ab30a655`.

### Fixed
- History toggle off hides Continue watching, saving continues.
- Audio/Subtitles panel: every track row visible again.
- History saving hardened: finish, stale-save, unknown duration.
- Red update dot on the About row too.
- Update dialog: cross to cancel, Release Page, Install now.

### Contributors
- [Chitrarthrai](https://github.com/chitrarthrai) — 4.1 interface and earlier core work [kept].
- Features, fixes and polish on the 4.1 base [modified/fixed].

## 4.5.5 — 12 Dec 2026 (versionCode 53)

APK: `nexplayer-4.5.5-phone-release.apk` — 50,494,890 bytes,
SHA-256 `8a36f84941979566265a7de635e73749de2cce7ab554541443eb80d2f6d268dc`.

### Added
- Keep hidden folders private: no history, no list entries.
- Update downloader with progress, manual install.
- Daily update check, red dot when an update exists.

### Fixed
- Code split into small chunks, dead code removed.
- Smoother UI, animations unchanged.
- Memory leaks fixed.
- JSON backup + 1,000-entry limit on every store.
- Visual artifacts cleaned across themes.

### Contributors
- [Chitrarthrai](https://github.com/chitrarthrai) — 4.1 interface and earlier core work [kept].
- Features, fixes and polish on the 4.1 base [modified/fixed].

## 4.5.1 — 12 Dec 2026 (versionCode 50)

APK: `nexplayer-4.5.1-phone-release.apk` — 50,470,524 bytes,
SHA-256 `32f35e449d7c19526b86c49394946aebf15aaef5190ec901da0a125ac09ea7f6`.
Installs over 4.0.3 and later builds, data and saved logins kept.

### Added
- New interface: Home with Continue watching, Favorite and Recently
  added; bottom navigation; folder screens with item menu (Rename,
  Move, Details), sorting and filters; copy progress sheet and
  name-conflict dialog; redesigned video and audio players.
- Themes: White, Dark, Dimm and System. Dimm rebuilt on a coral pink
  palette (beige Dimm replaced).
- Opening videos and audio from other apps ("Open with").
- Audio sleep timer with custom minutes; Stop in the audio player and
  notification; real audio quality badges (format, bit depth, sample
  rate, bitrate); real APK icons in lists.
- Settings: show/hide the Videos section, clear cache with measured
  size, clear history with entry count.
- Forgetting an SMB login now wipes everything stored for that server:
  login, history, track memory, favourites, cached listings and
  thumbnails. Reconnecting asks for credentials fresh.

### Fixed
- Hidden folders follow the "Show hidden media folders" setting.
- Password fields start masked; show/hide toggle works both ways.
- Audio pick carries to the next episode again, including track names
  with a "Track N -" prefix.
- Player: prompt pause on backgrounding, paused frame shown on return
  with no black screen and no auto-resume, guarded consistent seeking,
  progress bar updates in every state, no start/resume jitter.
- Lists: solid edges, no fading ghost effect, no sharp cut-off cards;
  folders open at the first file; names keep dots and dashes.
- Bottom navigation: low, straight, solid, seamless pill with gliding
  selection; content sits a small gap above it.
- Press overlay clipped to rounded shapes across the interface;
  audio placeholder corners clean; sleep timer pill clear of the
  seek-time row.

### Contributors
- [Chitrarthrai](https://github.com/chitrarthrai) — 4.1 interface
  [kept]: Home, bottom navigation, folder screens and item menu,
  sorting and filters, copy sheet, player and audio player redesign,
  White/Dark/Dimm/System themes. Earlier: VideoIndex, SecretStore,
  NexLog, added settings, security review and fixes, JSON saved-server
  store and migration.
- Interface fixes and polish on top of the 4.1 base [modified/fixed]:
  player reliability, Dimm coral pink palette, bottom navigation pill,
  audio player, list behaviour, press overlays, sleep timer, cache and
  history clearing, forget-login wipe.

## 4.0.3 — 10 Dec 2026 (versionCode 43)

APK: `nexplayer-4.0.3-phone-release.apk` — 50,069,229 bytes (47.7 MB),
versionCode **43**,
SHA-256 `524cb8d686c8f06372c7cf03a39cc230a7fe1f5800787dadfd28a55b46eddf5d`.

What: one real bug fix — audio memory now carries forward across the
whole folder, exactly like subtitles already do. New
`FolderAudioPrefs.java`, a direct mirror of `FolderSubtitlePrefs`.

How: picking an audio track now saves it BOTH per-file (`TrackPrefs`,
4.0.2) AND per-folder (`saveFolderAudioPick`). The folder pick is stored
as one JSON object in `Prefs` (`folder_audio_json`), folder URI -> track
name (or `__disabled__` for audio off), by track NAME, never index. On
open, restore precedence for audio is per-file pick > per-folder pick >
global preferred-language default; a stored name missing in the file
falls through to the next level. A later episode whose tracks don't
include the stored name falls back to the global default, same as
subtitles. `FolderSubtitlePrefs` and the per-file `TrackPrefs` behaviour
(1,000 cap + backup) are untouched.

Why: subtitles carried forward across a whole folder, but audio memory
was per-file only — the next episode in the same folder reverted to the
global language default instead of keeping the audio pick. Tested on
phone and TV — the fix works.

## 4.0.2 — 10 Dec 2026 (versionCode 42)

APK: `nexplayer-4.0.2-phone-release.apk` — 50,068,782 bytes (47.7 MB),
versionCode **42**,
SHA-256 `d8a777e483be747407bf26b87417d7307c740f94004079d22ee34735c387f5d6`.

What: one real bug fix — the player remembered the subtitle pick but
forgot the audio pick. New `TrackPrefs.java`: per-FILE audio + subtitle
memory, by track NAME, capped at 1,000 entries with a backup, exactly
like History.

How: picks are stored as one JSON object in `Prefs`
(`track_prefs_json`), keyed by the file's credentials-stripped URI (the
same `historyKey` History uses, so the SMB password is never stored).
Each entry is `{"audio": "<name>" | "__disabled__", "sub": "<name>" |
"__disabled__", "updated": <ms>}`. On open, restore precedence is
per-file pick > per-folder subtitle pick > global language default; a
stored name missing in the file falls through; nameless "Track N"
tracks are never stored (they're really indices). Picking audio in the
"Audio & Subtitles" panel now saves the pick (`saveFileAudioPick`);
picking a subtitle saves it per-file too (`saveFileSubPick`) in addition
to the existing folder save, so later episodes in the same folder still
inherit the folder pick. Cap: 1,000 entries, oldest by `updated` pruned
on save. Backup: the previous known-good string is copied to
`track_prefs_json_bak` before overwriting main; a corrupt main falls
back to the backup and restores it.

Why: found in testing — disabling the subtitles was remembered, but
changing the audio track was forgotten: reopening a dual-audio file
always re-applied the global preferred-language default. The player had
subtitle memory (per-folder) but NO audio memory at all.
`FolderSubtitlePrefs` is untouched. Nothing else changed: SMB,
copy engine, history cap/backup, VideoIndex, SecretStore, the
BrowserActivity split, the three new settings, external-vs-embedded
subtitle behaviour. Tested on phone and TV — the fix works.

## 4.0.1 — 10 Dec 2026 (versionCode 41)

APK: `nexplayer-4.0.1-phone-release.apk` — 50,067,205 bytes (47.7 MB),
versionCode **41**,
SHA-256 `ae558151ebb4785d6582112437a2390291e1f3219f3cc130014996d5ba4e21aa`.

What: one fix on top of 4.0 — the saved-server migration. Nothing else
changed.

How: `Prefs` now reads the released 3.4–3.5.5 `EncryptedSharedPreferences`
store FIRST, before trying the unreleased feature-branch plain-JSON
format. If the stored `servers_json` is empty while the legacy file
still exists, the empty store is dropped so the migration retries on
the next launch, and an empty store is never committed while a legacy
file exists.

Why: 4.0's migration opened the legacy encrypted file as a plain prefs
first (looking for the unreleased feature-branch JSON); the encrypted
read that followed came back empty, so it committed an empty server
list and the Local Network card showed no saved SMB servers. The login
itself was never lost — libVLC's own keystore (a separate store from
`Prefs`) still had it, which is why Add New Server showed files and
played without re-entering the password. Testing 4.0.1: the Local
Network card shows the saved server again after a manual re-save wrote
it into the new store. 4.0.1 is final.

## 4.0 — 10 Dec 2026 (versionCode 40)

APK: `nexplayer-4.0.0-phone-release.apk` — 50,067,190 bytes (47.7 MB),
versionCode **40**,
SHA-256 `031a28c9026a3158cb105984111c2d85a18f8dc0c874c7b4cddd138738151e31`.

What: a major version for a major internal change — the god activity is
split, and [Chitrarthrai](https://github.com/chitrarthrai)'s work lands:
his VideoIndex, SecretStore, NexLog, the JSON saved-server store with
migration, the security-review fixes, and three new settings. What you
see on screen is unchanged; everything that worked in 3.5.5 works the
same way.

How:
- The split: `BrowserActivity` went from 2,581 lines to 1,369. Its
  listing, selection, search and playback are now four own classes —
  `ItemSource`, `SelectionManager`, `SearchFilter`, `PlaybackLauncher`.
  The code was moved verbatim, no logic rewritten, so behaviour is
  unchanged and another developer can work on one part without
  breaking the rest. `Prefs`, `HistoryStore`, `SmbjCopy`,
  `SecretStore`, `VideoIndex` and `NexLog` are byte-identical to the
  pulled `main`.
- Chitrarthrai's VideoIndex: local All Videos through the MediaStore
  catalogue instead of a folder walk, so videos in deeper folders that
  the walk never reached now show up.
- Chitrarthrai's SecretStore: saved SMB passwords are sealed with a
  Keystore AES-256-GCM key (his own rewrite of the 3.4–3.5.5
  `EncryptedSharedPreferences` encryption). Servers are stored as JSON
  entries in `nexplayer_logins.xml` (a `|` in a password no longer cuts
  it short), excluded from backup and device transfer. Replaces the
  3.4–3.5.5 store; one-time migration carries logins over from the
  3.4–3.5.5 encrypted file, the pre-3.4 plain prefs, and the
  unreleased feature-branch store, then deletes the old copies.
  `security-crypto` is kept only to read the old file.
- Chitrarthrai's NexLog: the app's own logging.
- Three new settings (his): verbose / debug logs (writes `vlc.log`
  to the app cache), playback history on/off, show videos in
  `.nomedia` folders.
- Chitrarthrai's security review (`docs/SECURITY_REVIEW_3.4.md`) and
  its fixes: copy path-traversal checks, no plain-text SMB passwords,
  hashed password fingerprint in diagnostics, `vlc.log` cleanup,
  private APK staging, no symlink following.
- 4.0.1 (above) fixed the one bug this merge shipped: the migration
  wiped the saved-server list on first launch.

Why: 4.0 is a major bump because the internals changed this much even
though the screen looks the same — the split makes the code safe for
another developer to touch, and the new login store is the one every
screen now reads and writes through (`credsFor` / `saveServer` /
`savedHosts`).

## 3.5.5 — 10 Dec 2026 (versionCode 39)
- Watch history can no longer grow forever, and one corrupt history
  string can no longer wipe every resume position at once. Why: the
  history was one unbounded JSON string (`history_json`) — every video
  ever played added an entry, every save rewrote the whole string,
  every load re-parsed it, and a single unreadable string made
  `load()` reset everything to `{}`.
- History cap (`HistoryStore`, MAX_ENTRIES 1,000): on every save the
  oldest entries by "updated" timestamp are dropped until the history
  is back under 1,000. How: `prune()` sorts the entries oldest-first
  and removes only the overflow; the just-saved entry is always the
  newest, so it is never pruned. An already-over-cap history trims
  on the first save after the update. 1,000 entries is years of
  watching and still a small string (~150 KB).
- History backup (`history_json_bak`): on every save the last
  known-good history is copied to the backup BEFORE the new one
  overwrites the main. How: if the main ever comes back unreadable,
  `load()` falls back to the backup and restores it as the new main —
  a single bad write then loses at most the very last change, never
  the whole history. If the backup is unreadable too, only then does
  it reset to empty. Verified off-device: the shipped `load()` /
  `save()` / `prune()` logic was run through five cases (normal
  save+load, main corrupted, both corrupted, cap at 1,005 saves,
  backup contents) and behaved as designed in all five.
- The 3.5.4 delete hotfix is carried over unchanged (SmbjCopy share
  mode READ+WRITE+DELETE, ThumbnailLoader closes in a finally).
  Nothing else changed: resume, deletes and copy speeds work exactly
  as before. The Room/SQLite split-out is the proper long-term fix
  for history storage, not done yet.
- APK: `nexplayer-3.5.5-phone-release.apk` — 50,059,103 bytes (47.7 MB),
  versionCode 39, versionName 3.5.5,
  SHA-256 `f0cf3cfd9a19a7cd82c927af3bec73306e3b5fbd301459433a8c7164a68d947e`.
  (Code 38 was the cap-only 3.5.5 build, superseded by code 39 with
  the backup added; same file name.)

## 3.5.4 hotfix — 10 Dec 2026 (versionCode 36, version name still 3.5.4)
- Deletes of SMB files could fail with "File is in use" (Samba
  `NT_STATUS_SHARING_VIOLATION`) long after a copy or a thumbnail load.
  Two causes, both in our own code. Why it matters: the file was not
  open in any other app — our own handles were holding it on the server.
- `SmbjCopy`: openRead/openWrite now share READ+WRITE+DELETE (was
  READ-only / WRITE-only). How: the share mode is what tells Samba
  what others may do while a handle is open; without DELETE in it,
  any open copy handle blocked deleting that file. SMBJ's own code,
  jcifs and Windows Explorer all open with all three — a file manager
  must let the user delete a file even while a copy handle is open.
- `ThumbnailLoader`: the head-chunk download's stream closes now live
  in a `finally`. How: before, `out.close()`/`in.close()` sat after
  the read loop — if a read or write threw, the JCIFS stream (and the
  server-side handle) leaked until the app died, so the file stayed
  undeletable. Nothing else changed: same copy engine, same speeds,
  same delete flow.
- APK: `nexplayer-3.5.4-phone-hotfix-release.apk` — 50,058,662 bytes (47.7 MB),
  versionCode 36, versionName 3.5.4,
  SHA-256 `bd9418a5cd59c94dc19f72ab797efeaa1a80a8df604c1d2cecc817ea3bcde70b`.
  Installs over the 3.5.4/code 35 release (same key, higher code).

## 3.5.4 — 10 Dec 2026
- Uploads back to 16 workers x 512 KB — the same shape as downloads,
  no upload special-case at all. Why: with SMBJ signing off, the old
  worker-count data (measured with the signing tax) is worthless, and
  more, smaller chunks balance better and keep more requests in
  flight. Measured on the Cudy router, same 627 MB file: **63–66 MB/s
  stable both ways** — past CX File Explorer, at the Wi-Fi 5 link's
  real ceiling.
- APK: `nexplayer-3.5.4-phone-release.apk` — 50,058,447 bytes (47.7 MB),
  versionCode 35,
  SHA-256 `e2fbe72981059f624d421683f8330a1aeb4a581bc988dfceb0f8d9453438119b`.

## 3.5.3 — 10 Dec 2026
- SMBJ signing OFF, dialects pinned to SMB 2.1. Why: SMBJ signed
  every packet by default (signingEnabled=true) and the router's
  Samba advertises signing, so 3.5–3.5.2 paid an HMAC-SHA256 over
  every packet on BOTH the phone and the router's weak CPU — the
  hidden tax behind the upload stalling at 33. Result: upload
  33 → 39–41 stable (76 peak), download 44 → 69 stable.
- APK: `nexplayer-3.5.3-phone-release.apk` — 50,058,368 bytes (47.7 MB),
  versionCode 34,
  SHA-256 `d14734d5acfe4a82d2d205ac6295bd7208e303ad73e5813836888c1f84f8c269`.

## 3.5.2 — 10 Dec 2026
- SMBJ uploads now 1 worker x 8 MB chunks — a single sequential
  stream, the closest replica of CX's upload. Why: the router's USB
  disk writes ~39 MB/s as one sequential stream but only ~32 when
  streams write at scattered spots, so fewer, longer streams were
  the next thing to try. Result on the same file: 17–19 MB/s — the
  single *synchronous* stream was wrong too, which pointed at the
  signing tax fixed in 3.5.3.
- APK: `nexplayer-3.5.2-phone-release.apk` — 50,058,190 bytes (47.7 MB),
  versionCode 33,
  SHA-256 `1f0880f943e3d259344de5ceabaa1a385682dc635c5e589b43ece87342241413`.

## 3.5.1 — 10 Dec 2026
- SMBJ uploads now 4 workers x 2 MB chunks. Why: with the request-size
  problem gone, the bottleneck had moved to the router's USB disk, so
  fewer, longer streams were tried first. Result: 33 MB/s stable —
  still short of CX's 39, so 3.5.2 tried one stream.
- APK: `nexplayer-3.5.1-phone-release.apk` — 50,058,263 bytes (47.7 MB),
  versionCode 32,
  SHA-256 `08f24caf583d36a465dc28952ad169716d3bee922122690285cc990237ac04a8`.

## 3.5 — 10 Dec 2026
- New SMBJ copy engine (`com.hierynomus:smbj:0.14.0`, new
  `SmbjCopy.java`). How: one SMBJ connection + session + tree
  connect per share, random-access read/write handles; FileCopier
  tries SMBJ first for every SMB side and falls back to the jcifs
  engine on ANY SMBJ failure, so a failed SMBJ setup can only cost
  speed, never the copy. Discovery, share listing, delete, APK
  install and browse/playback are untouched (jcifs / libVLC).
  Why: jcifs-ng caps at 64 KB per SMB request, so the upload topped
  out at the router's ~460 small write requests/sec = 29 MB/s;
  SMBJ negotiates multi-credit and sends up to the server's max
  write size per request, so a 512 KB chunk is ONE request instead
  of eight. Proved against a local Samba 4.19 share (SMB 3.1.1,
  8 MB max write, 200 MB with matching checksum). Measured: download
  39 → 43–44 stable, upload 29 → 31–32.5.
- APK: `nexplayer-3.5-phone-release.apk` — 50,057,785 bytes (47.7 MB),
  versionCode 31,
  SHA-256 `dfa3097913470e8e993d9eaa76d90a35d371fae791d9312ca930bb6eefd77571`.

## 3.4.2 — 10 Dec 2026
- A revert, nothing else: 3.4.1's upload experiment is undone —
  FileCopier is back to uniform 16 workers x 512 KB chunks for every
  direction. Why: the upload numbers proved it backwards (4 workers
  → 18.5, 8 → 28, 16 → 29), so the scatter theory was wrong; the
  real ceiling is the router's ~460 small write requests/sec, and
  jcifs physically cannot send bigger than 64 KB. Everything from
  3.4.1 that was NOT the experiment is kept (TransferService,
  isCancelled()).
- APK: `nexplayer-3.4.2-phone-release.apk` — 49,743,124 bytes (47.4 MB),
  versionCode 30,
  SHA-256 `543328a7c1ca8d26fe91821abffd396597b2db835ebd5130a6f46969cee19bb3`.

## 3.4.1 — 10 Dec 2026
- Direction-aware copy (upload fix attempt): uploads now run 4 workers
  x 2 MB chunks while downloads keep 16 x 512 KB. Why: 16 workers
  helped a download (36 → 39 MB/s) but not an upload (28 → 29), and
  the suspect was the write pattern — 16 workers writing 16 chunks
  at scattered offsets at once, while CX writes one sequential
  stream.
- Background transfers (phone only): new foreground TransferService
  (dataSync) holds a partial wake lock + Wi-Fi lock while bytes move,
  with a notification showing the file name, a progress bar for the %,
  and `done of total` in human-sized units (MB for movies), plus a
  Cancel action that stops the copy, so a copy keeps
  going with the screen off or the app minimised. Why: the copy ran
  on a plain thread owned by BrowserActivity, and Doze / App Standby
  suspended the process's network and CPU when the app went away.
  TV does NOT get this.
- APK: `nexplayer-3.4.1-phone-release.apk` — 49,743,307 bytes (47.4 MB),
  versionCode 29,
  SHA-256 `bed8b6995379e3e937bed7b3f15313c77998f6322d7536696844868e9ddd2360`.

## 3.4 — 10 Dec 2026
- Password encryption: saved SMB logins now live in
  `EncryptedSharedPreferences` (AES256_GCM master key in the Android
  Keystore), never in plain prefs, with lazy one-time migration of
  pre-3.4 plaintext entries. Why: passwords were stored in plaintext
  (and rode along in auto-backup), on a player that keeps a saved
  login to the home server.
- SMB1 OFF by default, SMB2/3 by default (JCIFS minVersion SMB202
  when the toggle is off, max SMB311). Why: the Cudy router offers
  every dialect up to SMB 3.1.1 — it is NOT SMB1-only, so the old
  SMB1 default was an unmeasured inference. The "Prefer SMB 1"
  toggle stays as an escape hatch for genuine SMB1-only servers.
- 16 parallel copy workers (was 8) and jcifs signing off. Why:
  signing cost router CPU on every 64 KB packet and the home Samba
  does not require it.
- minSdk 21 → 23 (Android 5 gone; encryption needs API 23+). The
  first build was 94.9 MB because the minSdk bump flipped
  extractNativeLibs off; repacked with extractNativeLibs=true, back
  to 47.4 MB. Measured: download 36 → 39 MB/s; upload still 29.
- APK: `nexplayer-3.4-phone-release.apk` — 49,737,696 bytes (47.4 MB),
  versionCode 28,
  SHA-256 `55fc2eda27307058dbae496a3dcdd4ac6e2539e05eb23f128abad09422c3396a`.

## 3.3 — 9 Dec 2026
- Port of TV 3.0.1 + TV 3.3: All Videos header search/grid buttons
  no longer touch (8dp gap, same as the star button); "Scan network
  for servers" row removed from Local Network (scanning stays in
  "Add a new server"); SMB server/share rows get the same 8dp gap as
  folder rows. About still says dark theme (correct on phone).
- APK: `nexplayer-3.3-phone-release.apk` — 49,043,834 bytes (46.8 MB),
  versionCode 27,
  SHA-256 `dbfbeeb48722f2327658e4d4323033ae2d3ddf4de114d5cc7e3a283a6ed0c9c6`.

## 3.2 — 9 Dec 2026
- Favourites in pin order (first added = first shown): favourites are
  now stored as an ordered list instead of a set, so the alphabetical
  sort is gone. New pins go last, unpinning keeps the rest in place.
- APK: `nexplayer-3.2-phone-release.apk` — 49,044,513 bytes (46.8 MB),
  versionCode 26,
  SHA-256 `198b1e65c1839aade294062c127ff9e2c59fb888852e3106b56f156919d57a94`.

## 3.1 — 9 Dec 2026
- Favorites popup scrolls and CANCEL is always visible; favourites
  listed alphabetically.
- APK: `nexplayer-3.1-phone-release.apk` — 49,044,083 bytes (46.8 MB),
  versionCode 25,
  SHA-256 `ed16feea72f269ffea49c515976d1ebbebc9e425a162eaab77b3c1048a40212b`.

## 3.0 — 9 Dec 2026
- Favorite look fixed: the 2.5.9 nine-patches were drawn at 3x size,
  which made the cards look like eggs and hid the favourite names in
  the popup — reverted to the shared card background.
- APK: `nexplayer-3.0-phone-release.apk` — 49,044,189 bytes (46.8 MB),
  versionCode 24,
  SHA-256 `ed67b6ae2f01d024bc04f4d393a74690330a2cc63404fd012c057adf9db9dc06`.

## 2.5.9 — 9 Dec 2026
- Favorite refinements: 12dp gaps between favorite cards, Favorites
  popup styled like the TV one.
- APK: `nexplayer-2.5.9-phone-release.apk` — 49,063,695 bytes (46.8 MB),
  versionCode 23,
  SHA-256 `795db0a478620187a3a0fd361bf4662e0f227efd037a4ef6d5db66e49a447c53`.

## 2.5.8 — 9 Dec 2026
- Favorite is a section now, not a card: "Favorite" heading with the
  pinned folders in a horizontal row. All Videos is a real flat list,
  newest first, with search by name.
- APK: `nexplayer-2.5.8-phone-release.apk` — 49,041,540 bytes (46.8 MB),
  versionCode 22,
  SHA-256 `b0bf57f5750b92f7a3d6915bce51822249da3c003480c492d5540282e8295df7`.

## 2.5.7 — 9 Dec 2026
- Watched files can be deleted/copied again (paths with %20 were not
  decoded), the 10th file of a folder copies now, and SMB speed is
  fixed (per-worker connections).
- APK: `nexplayer-2.5.7-phone-release.apk` — 49,035,675 bytes (46.8 MB),
  versionCode 21,
  SHA-256 `cbc3a1b1200b53b6cf4b15ea87e0270aaf5506124fad4aecab5c067f56b38172`.

## 2.5.6 — 8 Dec 2026
- All hardcoded author values removed (same as TV 2.5.4): scans start
  from the real Wi-Fi gateway, one shared server sort (last-used first,
  then alphabetical), discovered names only, no more TR3000, no more
  sda1 / sda / USB share guesses, blank setup form, share name typed
  once and remembered for that server.
- APK: `nexplayer-2.5.6-phone-release.apk` — 49,034,519 bytes (46.8 MB),
  versionCode 20,
  SHA-256 `5ce4d483440f98f9b9d37e8d0e34f1d779a1429d07cbfbf5f5b818479b8d01cc`.

## 2.5.5 — 8 Dec 2026
- 30-second auto-save of watch history, ported from TV 2.5.3: while a
  video plays, the position is saved every 30 seconds, so a crash
  mid-play loses at most 30 seconds. Only while playing, never while
  paused. Same save in the audio service, so a crash mid-song keeps
  the audio position too.
- Up-next prompt only when the episode genuinely ended (position
  inside the last 3 minutes). An intentional Back mid-episode just
  returns to the folder quietly, with the resume position saved.
- No other changes; phone keeps background audio play, copy speed,
  everything else as 2.5.3.

## 2.5.4 — 8 Dec 2026
- Version bump only. No code changes from 2.5.3; About reads 2.5.4.

## 2.5.3 — 8 Dec 2026
- Fixed: SMB copy works again. 2.5.1 raised the JCIFS buffers and broke
  every copy ("Request size 261632 exceeds allowable size 65536"); buffers
  are back to 64 KB.
- Faster SMB copies: parallel chunked transfer (8 workers, 512 KB chunks,
  files ≥ 2 MB), up to ~20 MB/s (was 4–5 MB/s).

## 2.5.2 — 8 Dec 2026
- Fixed the phone launcher icon (was the TV-style one).

## 2.5.1 — 8 Dec 2026
- Selection bar + icons polish; removed 17 dead resources.
- Broke SMB copy (buffers raised to 262144 — fixed in 2.5.3).

## 2.5 — 8 Dec 2026
- Added folder delete/copy and multi-select + Select all (long-press enters
  selection; star is the only favourite path).

## 2.4 — 8 Dec 2026
- Added cross-platform file copy (Internal ↔ SMB ↔ OTG, every direction).

## 2.3 — 8 Dec 2026
- Fixed audio stopping on screen-off/minimise (foreground service).

## 2.2 — 8 Dec 2026
- Added file delete and the audio player UI: audio files open in a proper
  player with album art, not a black video screen.

## 2.1 — 7 Dec 2026
- TV features ported to phone.

## 1.0 — 7 Dec 2026
- Final phone build: SMB player with badges-only, resume, favourites,
  per-file hardware decoding, memory care. Streams deleted.
