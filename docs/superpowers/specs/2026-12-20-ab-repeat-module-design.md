# A-B Repeat module — design (short)

Date: 20 Dec 2026. Branch: `feature` (host 5.2.0 / versionCode 78, unreleased).
Owner: Chitrarth. Approved in conversation 20 Dec ("sounds right, go with
that"), plus the user's note: people seek or use −10 / +10 inside A–B.

## Why

Loop a short part of a video exactly (learners: a line, a step, a scene) and
look at it frame by frame. It is also the first real use of three 5.2 hooks:
the position alarm, pause/play and frame step.

## Goals

1. Official module `neel.nex.abrepeat` 1.0.0, `minHost` 78, contract v1,
   permissions `player-events` and `player-controls`, official key,
   signature v2. Phones only (the host skips module buttons on TV).
2. **A-B button** (own icon `ab.png`, feature `loop`, on by default):
   - tap 1: set A at the current position, chip "A 1:23.4";
   - tap 2: set B; B must be at least 500 ms after A, else chip
     "B must be after A" and nothing changes; then the loop starts, chip
     "Loop 1:23.4–1:31.0";
   - tap 3: clear, chip "Loop off".
3. **Loop rule**: at B (position alarm) seek to A and arm the alarm again —
   no pause, each pass ends at the same point.
4. **Seeking while a loop is set** (user's note):
   - a seek or ±10 inside A–B keeps looping (the alarm survives host seeks
     and fires when playback reaches B);
   - a seek before A plays on into the loop;
   - playback found past B (by more than 300 ms, checked on each position
     event, at most once a second) goes back to A — so +10 near B or a drag
     past B stays in the loop. To leave, clear the loop.
5. **Frame step**: two buttons ◀| and |▶ (icons `prev_frame.png`,
   `next_frame.png`, feature `frame-step`, **off** by default). Each tap pauses
   and moves one frame (`playerStepFrame`). Works with or without a loop.
6. The loop is forgotten when a new file starts or the player closes.
   Nothing is stored; no module screen beyond the feature switches.

## Non-goals

- No remembered loops per file, no loop list, no "pause at B" mode, no
  hold-to-step (tool buttons are tap-only), no speed control (the player has
  it).

## Anti-goals

- A loop that drifts (each pass ending later), or that keeps running after
  "Loop off" or on the next file.
- A seek inside the loop that silently ends it.
- Any crash or stuck playback when B is the file's last second.

## Approaches

- **Position alarm at B (chosen)**: exact (≈50 ms), the host already ignores
  seeks.
- **Position events only** (5.1 way, once a second): up to 1 s overshoot —
  used only as the safety net for "past B".

## Left to the builder

- Classes in `modules-src/abrepeat/java/neel/nex/player/modules/abrepeat/`,
  pure loop rules in a tested class (`AbLoop`) like Skip Intro's `SkipRule`;
  tests in `app/src/test/java/neel/nex/player/modules/abrepeat/`.
- Pack script `tools/pack-abrepeat-nx.sh` (copy of Skip Intro's), artwork via
  `make_art.py`, output `../nx-test-kit/9-ab-repeat/ab-repeat-1.0.0.nx`.
- Time format in chips: m:ss.d (h:mm:ss.d past an hour).
