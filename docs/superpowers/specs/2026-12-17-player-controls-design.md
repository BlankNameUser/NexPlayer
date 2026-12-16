# Player Controls module (neel.nex.playercontrols) — design

Date: 2026-12-17. Status: approved (option A).

## Intent
Player features live in modules the user can switch off, and the app
itself stays smaller. First real module on the 5.1 hooks (Hook Probe
proved them on a phone). Replaces the player's own lock button.

## Goals
- Brightness swipe on the left half, volume swipe on the right half,
  each showing the host level bar (`playerShowLevel`).
- Lock button in the player's usual lock spot with the player's lock
  icon (`ToolButton.replaces = TOOL_LOCK`, no own icon). Unlock works
  as today (tap shows the unlock icon, tap it to unlock).
- One switch per feature: `brightness`, `volume`, `lock`, all on by
  default.
- Phone player: the lock spot is empty unless a module fills it.

## Non-goals
- Volume boost above 100 % (later, needs libVLC volume).
- Any change to the TV player: TV never loads modules and keeps the
  host lock button.
- Moving the lock *mechanism* (input blocking, unlock icon) out of the
  host: modules call it through `playerSetInputLocked`.

## Anti-goals
- Two lock buttons on screen at any time.
- Changing the system brightness setting (window-only, resets when the
  player closes; no WRITE_SETTINGS).
- Swipes that fight system edge gestures or seek/tap (host already
  enforces >48 dp from edges, vertical only, off while locked).

## Approaches considered
- **A. Move the lock out on phones (picked).** Phone player shows no
  lock without the module; TV keeps the host lock. Matches the
  "modules replace the player's icons" direction. Cost: phone users
  without the module (Modules are off by default) have no lock.
- B. Fallback: host lock shows whenever no module claims the slot.
  Nobody loses the lock, but nothing really moves out (today's
  behaviour).
- C. Remove the host lock everywhere, TV included. TV users lose the
  lock with no way back.

## Decided
- Module 1.0.0, versionCode 1, contract 1, `"minHost": 77`,
  `"signing": 2`, signed with the official key in ../module-keys
  (never copied into a repo). Owner: Chitrarth (not Neel's code).
- Permissions: `player-controls` only.
- Brightness: start from `playerBrightness` (system level if the window
  follows it), full video height = full 0..100 %, floor 1 %.
- Volume: `AudioManager.STREAM_MUSIC`, 0..max, full height = full range,
  no system volume UI (flags 0).
- Module screen: short explanation of each feature; the host shows the
  switches. No settings page.
- Host (phones): `btnLockTool` hidden by default and kept as the
  placeholder a module button replaces; `refreshToolButtons` no longer
  re-shows it. TV (`TvUtil.isTelevision`) keeps it visible. The more-menu
  lock entry (id 6) is already not added.

## Left to the builder
- Icon/banner artwork for the module card (simple, white-on-accent).
- Exact wording of the module screen and feature names (<= 64 chars).
- Pack script shape (follow tools/pack-*-nx.sh + nxpack, as Hook Probe).
