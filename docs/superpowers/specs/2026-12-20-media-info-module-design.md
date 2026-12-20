# Media Info module — design

Date: 2026-12-20, revised the same day after the first phone build. Module
`neel.nex.mediainfo` 1.0.0, needs NexPlayer 5.2.0 (`minHost` 78), official
key, signature v2. Built on the 5.2 hooks `readMediaDetails` and
`playerMediaDetails`, plus two new 5.2 hooks (below).

## Intent

Check a file's quality and codec at a glance before playing it, like MX
Player's info dialog. The answer people want in one look: how sharp is it,
what is it encoded with, and will it play smoothly on this phone.

**Revision (user, 20 Dec):** the app already has a Details screen and the
player's "Video information". Media Info makes those richer instead of
adding a ⋮ row or a player button.

## Goals

- **Details screen** (file list ⋮ → Details), on video and audio files,
  local and SMB:
  - everything it shows today stays;
  - below it comes a **Media info** part: summary, hardware line, the
    cards and Copy.
- **Player ⋯ → Video information** opens the Media Info sheet instead of
  the player's plain dialog.
- With the module off, removed, or its switch off, both places are
  exactly as today.
- Kept from the first design:
  - the summary line;
  - the hardware decoding line;
  - cards for File, Video, each Audio track and Subtitles;
  - Copy.

## Non-goals

- No HDR / Dolby Vision (libVLC 3.6.5 does not report it).
- No ⋮ Media info row and no player tool button (both removed in this
  revision).
- Modules cannot change the rest of Details or the rest of the player's ⋯
  menu.

## Anti-goals

- Details or the player freezing while an SMB file is read.
- **A wrong value shown as fact.** That covers a guess, a "0", a
  single-track bitrate labelled as the file's bitrate, MP2 shown as MP3,
  a 4:3 HD file labelled 720p, and "✓ Hardware" when the profile was never
  checked.
- Any SMB login, server address or full path in the module's part or the
  copied text.
- Details looking different with the module off.

## Approaches

- **Entry points:**
  - (A) a link in Details;
  - (B) replace Details for media files;
  - (C) a separate ⋮ row (built first, then dropped);
  - **(D, chosen) the module's part inside Details plus a takeover of the
    player's Video information**: nothing added, two existing places made
    richer.
- **Display:** an MX-style sectioned sheet in the player (as before). In
  Details the same cards appear inline.

## New host hooks (5.2, additive, contract v1)

- **`NexModuleMediaInfo`**, a new optional interface a module object may
  implement. It needs the `media-info` permission. One module serves it:
  the first loaded one that has the feature on.
  - `String detailsFeature()`: the feature that switches the Details part.
  - `View createDetailsView(Activity a, String uri, String displayName)`:
    - called on the main thread when Details opens for a video or audio
      file;
    - `uri` is sanitized as for item actions;
    - return null to add nothing;
    - the host adds the view under its own rows, inside its scroll;
    - any exception → nothing added.
  - `String videoInfoFeature()`: the feature that switches the player
    takeover.
  - `boolean onVideoInfo(Activity player)`:
    - the player's ⋯ → Video information was tapped;
    - return true if handled, false to fall back to the host dialog;
    - any exception → the host dialog.
- Kit:
  - mirror the interface;
  - add it to `nxpack`'s 5.2 tier;
  - add R8 keep rules plus their test;
  - add a GUIDE note.

## The module's part in Details

```
MEDIA INFO
1080p · HEVC 10-bit · 5.1 E-AC-3
✓ Hardware decoding on this phone
[File] [Video] [Audio 1] [Subtitles] cards        [Copy]
```

- Opens with "Reading file…" and an indeterminate bar, then fills in.
  Errors show plain words and **Try again**.
- Its File card shows only what Details does not: Format and Bitrate.
  Size and length are already in Details.
- Colours come from the host palette.

## The sheet (player)

As before: name, summary, hardware line, cards, Copy and Close. It is
filled at once from `playerMediaDetails`, and playback is not paused.

## Fact rules (from the code review)

- **Resolution label:** take long = max(w, h) and short = min(w, h). A
  tier applies when long ≥ its width OR short ≥ its height: 3840/2160,
  2560/1440, 1920/1080, 1280/720, 854/480; >0 is "SD". So 1440×1080 is
  1080p.
- **Codec names:** `mpga` → "MPEG audio" (or "MP3" when the file's
  extension is mp3), `mpgv` → "MPEG-1/2", `bdpg` → "PGS".
- **Subtitle with no known codec:** just the language, with no "()".
- **File bitrate:** size×8000/duration when both are known. Otherwise
  the host's figure only if every video track reports its own bitrate.
  Otherwise no bitrate line.
- **Hardware line:**
  - the size is rounded up to the decoder's width and height alignment
    before the check;
  - **UNKNOWN** (no line) when the profile is known but not in the table,
    or when the decoder list could not be read;
  - when the profile is unknown (−1), the line is "Hardware decoder for
    this codec and size" instead of "✓ Hardware decoding on this phone".
- **Media extensions:** the module's list matches the formats NexPlayer
  opens, adding rm, rmvb, asf, divx, f4v, 3gpp, amr, ape, mpc, oga, aif
  and mid.

## Switches (features)

- `details` — "Media info in Details", default on.
- `video-info` — "Player Video information", default on.

## Permissions

`media-info` and `player-events` (the playing file's name for the sheet's
title). `item-actions` and `player-controls` are no longer needed.

## Module screen

As built, with updated text:
- where to find it (Details, and the player's ⋯ → Video information);
- On/Off badges for the two switches.

## Left to the builder

- Where exactly Details adds the view: under its info rows, above any
  "Remembered" row is fine.
- Loading `PhoneDecoders` on a background thread when Details opens, so
  its first use never blocks the UI.
- The sheet: guard `show()` against a finishing Activity, and dismiss it
  when the player is destroyed.
