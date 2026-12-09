# NexPlayer changelog (phone)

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
