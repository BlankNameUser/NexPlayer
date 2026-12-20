# Media Info module — design

Date: 2026-12-20. Module `neel.nex.mediainfo` 1.0.0, needs NexPlayer 5.2.0
(`minHost` 78), official key, signature v2. Built on the 5.2 hooks
(item actions, `readMediaDetails`, `playerMediaDetails`).

## Intent

Check a file's quality and codec at a glance before playing it, like MX
Player's info dialog. The answer people want in one look: how sharp is it,
what is it encoded with, and will it play smoothly on this phone.

## Goals

- ⋮ **Media info** on video and audio files, local and SMB.
- A **Media info** button on the player for the file that is playing.
- One bottom sheet, the same from both places (approach A below):
  - summary at the top;
  - sections for File, Video, each Audio track and Subtitles.
- **Hardware decoding line** (user-approved addition): whether this phone's
  hardware decoder handles this video's codec, profile and size.
- **Copy** button (user-approved addition): all details as plain text.

## Non-goals

- No HDR / Dolby Vision: libVLC 3.6.5 does not report it. Never claim it.
- No editing, no tags, no thumbnails, no folder summaries (folders get no
  entry).
- It does not replace the app's own ⋮ **Details** (location, dates, watch
  state): modules cannot change that screen. Media Info is its own row.

## Anti-goals

- The list or player freezing while an SMB file is read.
- Showing a wrong value: a guess shown as fact (for example "8-bit" when
  the profile does not say), or "0" for something unknown. Unknown values
  are left out.
- Any SMB login, server address or full path in the sheet or the copied
  text: the sheet shows the file name only.
- "Can't play" wording when there is no hardware decoder: VLC still
  decodes it in software.

## Approaches

- **A — sectioned bottom sheet, MX-style (chosen).** Slides up over the
  list or the player; closing returns to where you were; room for a
  loading state and errors.
- B — full module page. Rejected: leaving the list or player is too slow
  for a quick check.
- C — summary chip only, tap for more. Rejected: a chip cannot show the
  few-second SMB read or an error.

## The sheet

```
Movie.2024.mkv
1080p · HEVC 10-bit · 5.1 E-AC-3
✓ Hardware decoding on this phone
FILE      Format Matroska · Size 4.2 GB · Length 2:01:14 · Bitrate 4.6 Mb/s
VIDEO     HEVC Main 10 · 1920×1080 · 23.976 fps · 16:9
AUDIO 1   English · E-AC-3 · 5.1 · 48 kHz · 640 kb/s
SUBTITLES English (SRT), Hindi (ASS)
                                   [Copy] [Close]
```

- **Summary line:**
  - a resolution label from the frame size (2160p, 1440p, 1080p, 720p,
    480p, else SD), taking the larger side so cropped widescreen still
    counts;
  - the video codec's friendly name plus bit depth;
  - the first audio track's channel label and codec.
  - Audio-only files show codec · channels · sample rate.
- **Bit depth comes only from the profile:**
  - HEVC Main 10 → 10-bit, Main → 8-bit;
  - H.264 High 10 → 10-bit, Baseline/Main/High → 8-bit;
  - VP9 profile 2/3 → 10-bit, 0/1 → 8-bit;
  - anything else → not shown.
- **Friendly names:** a module table maps libVLC codec codes (`hevc`,
  `h264`, `av01`, `VP90`, `mp4a`, `a52 `, `eac3`, `dtsh`, `flac`, `opus`,
  `subt`, `ssa `, …) to names. An unknown code is shown trimmed and
  uppercased.
- **Channel labels:** 1 Mono, 2 Stereo, 6 5.1, 8 7.1, otherwise "N ch".
- **Hardware decoding line** (video only):
  - asks the phone's decoder list for a hardware decoder of the codec's
    type that supports the size and, when known, the profile;
  - ✓ "Hardware decoding on this phone" when one exists;
  - otherwise "Software decoding: high resolutions may stutter";
  - no line for codecs without a known decoder type.
- **Loading:**
  - from ⋮ the sheet opens at once with the file name and "Reading
    file…" and a progress bar, then fills in;
  - errors show the host's plain words ("Can't read this file", timed
    out) with a **Try again** button.
- **From the player:** filled at once from what the player already has;
  playback is not paused.
- **Copy:** the same lines as plain text to the clipboard, then a "Copied"
  toast.

## Switches (features)

- `menu` — "⋮ Media info", default on.
- `player` — "Player button", default on.

## Permissions

`item-actions`, `media-info`, `player-controls`.

## Module screen

A short themed how-to in the A-B Repeat style:
- where to find Media info;
- what the summary and the hardware line mean;
- the HDR limit, in one line;
- On/Off badges for the two switches.

## Left to the builder (my calls, to check)

- Sheet built as a bottom-gravity dialog styled with the host palette (as
  the Updates / A-B Repeat cards).
- Icons drawn by `make_art.py`: an "i" in a circle, 96 px antialiased.
- Item-action id `info`, tool-button id `info`; frame rate shown to 3
  decimals only when not whole (23.976, 25, 60).
- Pure logic (labels, bit depth, names, copy text) in plain classes with
  unit tests; the hardware check is behind a small interface so tests can
  fake it.
