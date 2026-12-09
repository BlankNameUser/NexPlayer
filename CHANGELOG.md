# NexPlayer changelog (phone)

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
