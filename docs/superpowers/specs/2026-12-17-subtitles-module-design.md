# Subtitles module (neel.nex.subtitles) — design

Date: 2026-12-17. Status: approved (auto re-attach: yes).
MODULES_PLAN.md Phase 3.1.

## Intent
Take the OpenSubtitles client out of the app so the APK carries no
internet API client and no API-key storage, and bring subtitle
downloads back as an optional module. The feature was removed from the
app in 5.0.7; its three classes (`SubtitleModuleApi`,
`SubtitleModuleDialog`, `SubtitleModuleStore`, ~740 lines) are dead
code today.

## Goals
- App: delete the three classes, their tests' app-side copies
  (`SubtitleModuleGuardTest`, the subtitle cases in
  `VaptHardeningTest`), and nothing else that still works. Keep the
  5.0.7 start-up wipe of old `subtitle_module` data.
- Module `subtitles-1.0.0.nx`, id `neel.nex.subtitles`, official key,
  signature v2, `minHost` 77:
  - **Download subtitles** row at the bottom of the subtitle column
    in the player's Audio & Subtitles panel (feature `download`, on by
    default). No tool-row button (user's call, 17 Dec: module controls
    sit where the player's own controls for that job already are).
  - Tap: the panel closes and a dialog opens with this video's past downloads on top (tap one to
    attach), then language, query (prefilled from the cleaned title),
    results. Local files search by moviehash + query; SMB by query.
  - Pick a result: download into the module's private folder, attach
    with `playerAddSubtitle(select=true)`, remember it for this video.
  - **Auto re-attach** (feature `auto-attach`, on by default): when the
    same video plays again, its last chosen subtitle is attached and
    selected.
  - Settings page (`NexModuleSettings`): API key + how-to, optional
    username/password, default language, downloaded-files list with
    Delete selected / Clean all, total size.
- Host additions (5.1 is unpublished, additive):
  - New optional interface `NexModuleTrackActions`: a module adds
    rows to the subtitle column of the Audio & Subtitles panel. Same
    rules as tool buttons: "player-controls" permission, one manifest
    feature per row, a module that throws is skipped, phones only.
  - One small hook so a module learns which player screen started
    playing which video (needed for auto re-attach). Gated by the
    "player-events" permission, main thread, a module that throws is
    skipped.
  - `playerAddSubtitle` accepts only files inside the app's private
    files folder (canonical path check), as its doc already says.

## Non-goals
- Subtitle offset sync and style presets (listed in the plan; later).
- Uploading subtitles, OpenSubtitles account management.
- TV (TV never loads modules).

## Anti-goals
- API key, password or token ever stored in plain text, logged, or
  backed up (sealed with the module's own Android Keystore AES-GCM key,
  the SMB Server pattern; key deleted when the module is deleted).
- Any non-HTTPS request; subtitle bigger than the host's 5 MiB limit;
  zip bombs (keep the 200-entry cap; size cap lowered from 10 MiB to
  the host's 5 MiB so a download never fails at attach time).
- SMB logins reaching the module or OpenSubtitles (the module only
  sees sanitized URIs; video identity is a hash of that URI).
- A broken module or network error affecting playback.

## Approaches considered
- **Auto re-attach with a small host hook (picked).** Same behaviour
  as the old feature; costs one additive host call.
- Button-only, no host change: past downloads listed first in the
  dialog, one tap to attach. Simpler, but every replay needs a tap.
- Keep the classes in the app behind a switch: no APK or VAPT gain;
  defeats the purpose.

## Decided
- Code moves to `modules-src/subtitles/`, pack script
  `tools/pack-subtitles-nx.sh` (NX_SIGN_V2=1), release in
  ../NexPlayerModules with README line.
- Permissions on the manifest: `player-controls`, `player-events`;
  docs/VAPT.md gets the module's line (endpoint
  api.opensubtitles.com, data stored, permissions).

## Left to the builder
- Exact name/shape of the new host hook.
- Module storage layout and index format (old Store's path-keyed index
  is a fine start).
- Package art (icon and banner); the row itself has no icon.
