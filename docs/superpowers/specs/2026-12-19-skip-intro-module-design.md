# Skip Intro module (Phase 4, Wave B) — design

Date: 19 Dec 2026. Branch: `feature` (host 5.1.0 / versionCode 77, released).
Owner: Chitrarth.

## Why

Watching a series means scrubbing past the same intro every episode. Mark
the intro once per show and every episode skips it on its own. It is the
first Phase 4 module and it must ship **without a host change**: 5.1.0 is
public, so its contract is frozen and a new host call would mean a 5.2
release first.

## Decisions (Chitrarth, 19 Dec)

- **Auto-skip, not a tap-to-skip button.** A floating "Skip intro" button
  over the video needs a new host call (5.2). Auto-skip works on 5.1 today.
- Design as proposed in the conversation: mark with a tool-row button,
  markers per folder, credits skip too, a module screen to edit or clear.

## Goals

1. Official module `neel.nex.skipintro`, `minHost` 77, contract v1, signed
   with the official key, signature v2.
2. Mark the intro start, intro end and credits start of the file playing,
   from one tool-row button on the player.
3. Every file in the same folder skips the intro, and jumps to the end at
   the credits, with a short chip ("Intro skipped", "Credits skipped").
4. A module screen lists saved folders with their times: edit, clear, and
   an auto-skip switch per folder.
5. Two feature switches: `intro` (Skip intro, on) and `credits`
   (Skip credits, on).

## Non-goals

- No floating Skip button, no host change, no new permission beyond
  `player-events` and `player-controls`.
- No automatic intro detection (audio fingerprinting): a module has no
  access to the audio.
- No per-episode markers. One marker set per folder. Shows whose intro
  moves between episodes are a known limit (see below).

## Anti-goals (a failure even if it works)

- Skipping when the user seeks into the intro on purpose, or skipping
  twice in one playback.
- Skipping in a folder nobody marked, or with a half-finished marker
  (start without end).
- A skip that loses the user's place: never seek backwards, never past
  the file's end.

## How it works

**Contract used (all 5.1, already released):**
`NexModulePlayerControls` (one `ToolButton`), `ModuleHost.PlayerEvents` +
`PlayerScreenEvents` (start, position once a second, stop, player
Activity), `playerSeek`, `playerPosition`, `playerShowChip`,
`featureEnabled`, module screen (`createScreen`).

**Folder key.** The URI from `onStart` is sanitized by the host (no login,
query or fragment; SMB arrives as `smb://host/share/path`). The folder is
the URI without its last path segment. Stored under SHA-256 of that string,
with the folder's display name (last segment) and the full folder string
kept for the module screen. Local and SMB copies of one show are separate
folders.

**Marking.** The tool button (`id "mark"`, label "Skip intro", own white
glyph PNG made by a `make_art.py`, goes after the host's buttons) opens a
small dialog on the player showing the current position and the folder's
saved times:
- Intro starts here (now 1:05)
- Intro ends here
- Credits start here
- Clear this folder
Each row stores `playerPosition()` at the moment of the tap, then a chip
confirms ("Intro start 1:05"). When start and end are both set and
end > start + 5 s, the chip says "Intro 1:05–2:35 saved for this folder".
An end earlier than the start is refused with a chip.

**Skipping.** On `onPosition(pos)` for a folder with markers and its
auto-skip on:
- Intro (feature `intro` on, start and end set): if the previous position
  was before `start`, `pos` is in `[start, end - 2 s)`, and
  `pos - prev <= 2.5 s` (natural playback, not a seek), then
  `playerSeek(end)` and chip "Intro skipped". At most once per playback.
- Credits (feature `credits` on, credits set, duration known): same rule
  with `[credits, duration - 2 s)`; seek to `duration - 500 ms`, chip
  "Credits skipped". The player's own end-of-file handling (Up next) then
  runs.
- A file that starts inside the intro (resume) is not skipped: `prev` is
  unset on the first position.

**Storage.** Module-private SharedPreferences `skipintro`, one JSON per
folder key: `{name, folder, start, end, credits, auto}` (ms, -1 = unset).
Deleting the module deletes it (`onRemove`), and the removal prompt says
how many folders are saved.

**Module screen.** Styled like the Updates/SMB Server screens (frosted
cards, palette colours). One card per saved folder: name, the times
("Intro 1:05–2:35 · Credits 21:40"), an auto-skip switch, Edit (dialog with
mm:ss fields) and Clear. An empty state explains how to mark from the
player. Settings page: a short "how it works" text.

## Known limit (tell the user in the module description)

Shows with a cold open of varying length have their intro at a different
time each episode. A per-folder marker will skip the wrong part there; the
per-folder auto-skip switch turns it off for that show.

## Testing

- Unit tests (JVM, like the other modules' guard tests): folder key,
  skip rule (natural play vs seek, once per playback, resume inside the
  intro, half-set markers, credits near the end), JSON round trip,
  mm:ss parsing, pack script manifest (id, minHost 77, permissions,
  features, output path).
- Phone test: mark on one episode, play the next in the same folder,
  seek into the intro (no skip), resume inside the intro (no skip),
  credits jump to the end, both switches, edit/clear, SMB folder.

## Left to the builder

Dialog layout, exact chip wording, the glyph, file split under the
599-line limit, test names.
