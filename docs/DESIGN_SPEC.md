# NexPlayer — Design Spec (from the "NexPlayer app screens" canvas)

Source: claude.ai design canvas "NexPlayer app screens" (20 screens × 3 themes = 60 artboards).
Extracted 2026-12-10, canvas version `1796924123-256e`. The raw artboard exports were removed on 2026-12-12 once the redesign was built; export again from the canvas if needed.

All sizes are CSS px in the design = **dp** on Android (text px = **sp**). Phone frame 390 × 844 portrait; player screens 844 × 390 landscape.
Font everywhere: **Roboto** (400 / 500 / 700). No other family.

---

## 0. How the three pages relate

- Pages: **White** (`light`), **Dark** (`dark`), **Dimm** (`dimm`).
- The Dark and Dimm artboards are **byte-identical to White** except for the theme default. Every layout, size, text and behaviour below applies to all three; only the colour tokens in §1 change.
- **Player, Audio & subtitles panel and Audio player do not use theme tokens at all**. They are identical on all three pages (always dark, always blue #0084FF).

---

## 1. Colour tokens (the design's own CSS variables)

| Token | White | Dark | Dimm | Used for |
|---|---|---|---|---|
| `--bg` | `#FFFFFF` | `#18191A` | `#F4EFE8` | Screen background |
| `--card` | `#EEF4FC` | `#242526` | `#E5D9CC` | Cards, rows, tab bar, bottom sheets, dialogs, switch knob |
| `--text` | `#050505` | `#E4E6EB` | `#403A35` | Primary text, header icons |
| `--text2` | `#65676B` | `#B0B3B8` | `#6E6258` | Secondary text, meta, inactive tab, ⋮ icon, chevrons |
| `--divider` | `#DCE4EE` | `#3A3B3C` | `#C9BBA6` | 1px card borders, row dividers, sheet handle, segmented-control track (CopyPicker), progress track |
| `--accent` | `#0084FF` | `#0084FF` | `#EA9897` | Primary button fill, progress fills, selected chip fill |
| `--accent-fg` | `#0084FF` | `#4DA3FF` | `#BD6868` | Accent icons, links, active tab, switch ON track, radio/checkbox tint, selected borders |
| `--accent-ink` | `#006DD6` | `#4DA3FF` | `#BD6868` | Accent text on `--accent-soft` (pills, "STEP 1 OF 2", "New folder", 46%) |
| `--accent-soft` | `#DCEBFF` | `#1B2A3D` | `#F5DDD8` | Icon tiles, soft pills, "Up next" badge bg, selected row bg |
| `--on-accent` | `#FFFFFF` | `#FFFFFF` | `#403A35` | Text on `--accent` fill |
| `--red-soft` | `#FDECEA` | `#3A2320` | `#FDECEA` | Delete-dialog icon circle |
| `--muted` | `#E2E9F3` | `#3A3B3C` | `#F8F3EA` | Watched badge bg, Cancel buttons, segmented-control track (Settings) |
| `--off` | `#8A8D91` | `#B0B3B8` | `#6E6258` | Switch OFF track, unselected check circle |

### Fixed colours (do NOT change with theme)
| Value | Where |
|---|---|
| `#1B2A3D` | Video thumbnail placeholder (all lists, Details hero, sheet thumb, album art slot) |
| `rgba(0,0,0,0.8)` + `#FFFFFF` | Resolution badge on thumbnails |
| `#E6F4EA` bg / `#1E7E36` text | "Resume" badge (Home card + rows) |
| `#D32F2F` | Delete action text/icon, Delete button fill, delete icon in dialog |
| `rgba(5,5,5,0.4)` | Scrim behind bottom sheets and dialogs |
| `rgba(255,255,255,0.3)` | Progress track over thumbnails |
| `#FFFFFF` | Check-mark inside selected circle |

### Player palette (fixed)
| Value | Where |
|---|---|
| `#000000` | Player root |
| `#2A3442` | Stand-in for the video frame (mock only) |
| `rgba(0,0,0,0.8)` → transparent | Top scrim 110px, bottom scrim 150px |
| `#CCCCCC` | Player subtitle line |
| `rgba(255,255,255,0.45)` | Seek bar buffered |
| `rgba(255,255,255,0.3)` | Seek bar track |
| `#0084FF` | Seek progress + thumb, audio-player pause button |
| `rgba(0,0,0,0.2)` + 2px `#FFFFFF` border | Centre play/pause ring, Details play ring |
| `rgba(255,255,255,0.16)` | "Next episode" pill |
| `rgba(0,0,0,0.5)` | Tracks panel scrim |
| `#1E1E22` | Tracks panel |
| `#AAAAAA` | Tracks panel headings, subs, notes |
| `rgba(0,132,255,0.18)` bg + `#4DA3FF` text | Selected track row |
| Audio player: `#18191A` bg, `#242526` queue card, `#E4E6EB` text, `#B0B3B8` muted, `#3A3B3C` track, `#4DA3FF` current queue item / art label |

### ⚠ Design vs current app (`res/values/colors.xml`)
The canvas **changes** some White values. Decide which wins before coding:

| Role | App today | Canvas |
|---|---|---|
| Screen bg (`nex_bg`) | `#F5F7FA` | `#FFFFFF` |
| Card (`nex_card`) | `#FFFFFF` | `#EEF4FC` (blue-tinted cards on white) |
| Divider | `#E4E6EB` | `#DCE4EE` |
| Pale accent (`nex_blue_light`) | `#E7F3FF` | `#DCEBFF` |
| Resume badge text | `#1E8E3E` | `#1E7E36` (better contrast) |
| Up next badge | fixed `#E7F3FF` / `#0084FF` | themed `--accent-soft` / `--accent-ink` |
| Watched badge bg | fixed `#F0F2F5` | themed `--muted` |
| New tokens | — | `--muted`, `--off`, `--accent-ink` split from `--accent-fg` |

---

## 2. Type scale (Roboto)

| Style | Size / weight | Used on |
|---|---|---|
| Welcome title | 26 / 700, lh 1.2 | Welcome |
| Screen title | 24 / 700 | Home "NexPlayer", Permissions, All videos, Settings |
| About name / audio title | 22 / 700 | About, Audio player |
| Dialog title | 20 / 700 | Rename, Delete |
| Toolbar title | 18 / 700 | Folder headers, Add SMB server, Details, Copy to…, Selection count, conflict dialog, Details file name (lh 1.3) |
| Section title | 17 / 700 | Home sections |
| Button | 16 / 700 | Full-width primary buttons, player title (16/700) |
| Row title | 15 / 700 | List rows, cards, Welcome points, sheet header |
| Body | 15 / 400 | Settings rows, sheet actions, inputs, About rows |
| Small row title | 14 / 700 | Home "Browsing" + "Recently added", grid tiles |
| Body small | 14 / 400 | Permissions lead (lh 1.45), dialog body (lh 1.45), About blurb (lh 1.5), checkbox label |
| Label | 13 / 500–700 | Pills, chips, "See all", sort button, Settings group heads (700, `--text2`), Details rows (k 400 / v 500), field labels (500) |
| Caption | 12 / 400 | Meta lines, footnotes, breadcrumbs |
| Badge | 11 / 700, pill 999, pad 1×7 (Home "Resume" 12/700 pad 2×8) | Status badges, "Recommended" |
| Tab label | 11 / 500 | Bottom nav |
| Res badge | 10 / 700, radius 4, pad 1×4 | Thumbnails |
| Overline | 12 / 700, letter-spacing 0.4 | "STEP 1 OF 2"; tracks panel headings 13/700 ls 0.4 |

---

## 3. Shapes, sizes, spacing

- **Radii**: 4 (res badge) · 8 (sheet thumb) · 9/10 (segmented buttons, small thumbs) · 12 (icon tiles, icon buttons, grid buttons) · 14 (inputs, segmented track) · 16 (list rows, settings cards, grid tiles, tracks panel) · 18 (Home cards, info cards, SMB card, Details hero) · 20 (bottom sheets top corners, album art) · 22–24 (dialogs 24, primary button 24, search field 22) · 999 (pills, badges).
- **Touch targets**: icon buttons 44×44; ⋮ buttons 44×44 (grid tiles 36×40); primary buttons 52 high; dialog buttons 44–48; sheet actions 46 high; settings rows min 48.
- **Icon tile**: 40×40 (36×36 on Favorite cards), radius 12, `--accent-soft`, icon 22 (20) `--accent-fg`.
- **Icons**: Material filled 24-viewBox paths. Header/back 24, header actions 22, inline 18–20. Full path list in Appendix A.
- **Thumbnails**: list rows 88×50 r10; Home continue 120×68 r12; Recently added 72×40 r10; grid 16:9; Details hero full width × 188 r18; sheet 56×32 r8.
- **Progress on thumbnails**: bottom bar 3px (rows/grid) or 4px (Home/Details), fill `--accent`, width = % watched.
- **Card**: `--card` + 1px `--divider`.
- **Bottom nav**: top border 1px `--divider`, bg `--card`, padding 6/8/14; 4 equal items, icon 24 + label 11/500, gap 2, item pad 6 vertical. Active `--accent-fg`, inactive `--text2`. Items: Home · Videos · Network · Settings.
- **Folder header** (Browser, menus, grid): padding 14/8/6, gap 4: Back 44 · [title 18/700 + breadcrumb 12 `--text2`, both ellipsized] · Search 44 · Grid/List toggle 44.
- **Sub-page header** (SMB, Details, About, Copy): same padding, Back + title 18/700.
- **Scrim**: `rgba(5,5,5,0.4)` full screen.

---

## 4. Screens

### 4.1 Welcome (onboarding, Step 0)
- Padding 72 top, 24 sides, 32 bottom; column; content centred.
- App icon 96×96 r24 → title "Welcome to NexPlayer" (26/700, margin-top 28) → body 15/400 lh 1.5 `--text2`, max-width 300, margin-top 10:
  "Your movies and shows, beautifully organised. Plays almost anything — from your phone, a USB drive or your home server."
- 40px gap, then 3 feature cards (gap 12, left-aligned): pad 14, r18, card + divider; icon tile 40; title 15/700; sub 13 `--text2` margin-top 2.
  1. ▶ **Real VLC codecs** — 1080p series and 4K HDR movies
  2. server **Your home server** — Finds SMB shares on your Wi-Fi
  3. replay **Picks up where you left off** — Resume, Up next, audio and subtitle memory
- Bottom: **Continue** button (52h, r24, `--accent`, `--on-accent` 16/700) → Permissions. Under it "Powered by VLC" 12 `--text2`, margin-top 14.

### 4.2 Permissions (Step 1 of 2)
- Padding 56/24/32.
- Overline "STEP 1 OF 2" (12/700, `--accent-ink`, ls 0.4) → "Permissions" 24/700 (mt 8) → "Choose how NexPlayer finds your media. You can change this later in Settings." 14 lh 1.45 `--text2` (mt 8).
- Radio group (mt 24, gap 10). Each option: label card pad 14, r18, `--card`; border **2px `--accent-fg` when selected**, else 1px divider; radio 20×20 tinted `--accent-fg`; title 15/700 + (selected) "Recommended" badge (11/700 `--accent-ink` on `--accent-soft`); sub 13 lh 1.4 `--text2`.
  1. **All file access** (selected, Recommended) — Auto-discover media and use external subtitles
  2. **Access to standard media** — Only videos, music and photos in shared folders
  3. **SMB User Mode** — Play from a network share (router / NAS) — auto-scan, pick a server, sign in if needed
  4. **No file access** — No auto-discovery and no external subtitles
- Bottom: **Continue** (→ Add SMB server) and text button **Skip for now** (44h, 15/500 `--text2`, mt 8) → Home.

### 4.3 Add SMB server
- Header: Back (→ Permissions) + "Add SMB server".
- Main pad 8/16, gap 20.
- **Found on your Wi-Fi** card (r18, pad 6 vertical): head row pad 8×16 with title 15/700 + **Scan again** pill (32h, r16, `--accent-soft`, `--accent-ink` 13/700). Server rows pad 10×16, gap 12: icon tile 40 (server icon), name 15/700, sub 12 `--text2`, chevron 20 `--text2`. Tap → Browser.
  - NAS-Home · 192.168.1.20 · SMB 3.1.1
  - Router-Storage · 192.168.1.1 · SMB 2
- **Or add it manually** (15/700), fields gap 12. Each: label 13/500, input 48h, pad 0×14, r14, 1px divider, `--card`, 15/400.
  | Label | Placeholder | Type |
  |---|---|---|
  | Server IP or name | e.g. 192.168.1.20 | text |
  | Share | Blank = auto-detect | text |
  | Username | Optional | text |
  | Password | Optional | password |
- Footnote 12 lh 1.4 `--text2`: "Your login is encrypted on this phone and never leaves it."
- Bottom (pad 16/16/28): **Connect** primary → Browser.

### 4.4 Home
- **Header** pad 20/16/12, gap 12: app icon 40×40 r10 · "NexPlayer" 24/700 lh 1.15 + "Your movies & shows" 13 `--text2` · **Search** button 40×40 r12 `--accent-soft`, icon 22 `--accent-fg` → All videos.
- Main pad 4/16/0, section gap 20, each section gap 10, headers 17/700.
- **Continue watching**: one card, pad 10, r18, card + divider, gap 12. Thumb 120×68 r12 `#1B2A3D` with centred white play 28 and bottom 4px track (white 30%) + 62% `--accent`. Text: "S01E04 · Crossing" 15/700 ellipsized; "Severance · 17 min left" 12 `--text2` mt 4; **Resume** badge (12/700, `#1E7E36` on `#E6F4EA`, pad 2×8) mt 6. Tap → Player.
- **Favorite** + "See all" link (13/500 `--accent-fg`) → Browser. Two equal cards side by side, gap 12, 96 tall, pad 12, r18: top row icon tile 36 (folder) and star 18 `--accent-fg` at top-right; bottom name 15/700 + sub 12.
  - Severance · NAS · 18 episodes
  - Movies 4K · NAS · 42 videos
- **Browsing**: 2-column grid, gap 12. Tile pad 12, r18, gap 10: icon tile 40 + name 14/700 + sub 12 (both ellipsized).
  - storage **Internal memory** — Files on this phone → Browser
  - server **Local Network** — SMB on your Wi-Fi → Browser
  - usb **USB storage** — Drive connected → Browser
  - add-circle **Add server** — Add SMB server → Add SMB server
- **Recently added** + "All videos" link → All videos. Rows gap 8, row gap 12: thumb 72×40 r10 `--accent-soft` with res badge (r4, offset 4/4); name 14/700; sub 12.
  - Dune: Part Two (2024) · Movies 4K · 2 h 46 min · 4K
  - S01E05 · The You You Are · Severance · 52 min · 1080p
  - Arrival (2016) · Internal · 1 h 56 min · 1080p
- Bottom nav, Home active.

### 4.5 Folder (list) — interactive, "tap ⋮"
- Folder header: "Severance" / "NAS-Home › TV › Severance"; Search → All videos; Grid → Folder grid.
- Toolbar row pad 4/16/10, space-between:
  - **Up next pill** (36h, r999, pad 0 14 0 10, `--accent-soft`, 13/700 `--accent-ink`, play 18): "Up next · S01E05" → Player.
  - **Sort** text button (36h, 13/500 `--text2`, sort icon 18): "Name A–Z".
- List pad 0/12, gap 8. **Row**: pad 8 4 8 8, r16, card + divider, gap 12.
  - Folder: 88×50 r10 `--accent-soft` tile with folder icon 26 `--accent-fg`.
  - Video: 88×50 r10 `#1B2A3D`, res badge bottom-right (right 4, bottom 6), 3px progress at bottom.
  - Text (tap → Player): name 15/700 lh 1.25 ellipsized; meta row mt 4, gap 6: sub 12 `--text2` + optional badge.
  - ⋮ button 44×44 r12, icon 22 `--text2`, aria "More options for {name}" → opens sheet.
- Badges: **Watched** (`--muted` / `--text2`), **Resume** (`#E6F4EA` / `#1E7E36`), **Up next** (`--accent-soft` / `--accent-ink`). 11/700, pad 1×7.
- Data:
  | Name | Sub | Res | Badge | Progress |
  |---|---|---|---|---|
  | Season 2 (folder) | 10 videos · 21.4 GB | — | — | — |
  | S01E01 · Good News About Hell | 57 min · 2.1 GB | 1080p | Watched | 100% |
  | S01E02 · Half Loop | 53 min · 1.9 GB | 1080p | Watched | 100% |
  | S01E03 · In Perpetuity | 55 min · 2.0 GB | 1080p | Watched | 100% |
  | S01E04 · Crossing | 17 min left · 1.8 GB | 1080p | Resume | 62% |
  | S01E05 · The You You Are | 52 min · 1.9 GB | 1080p | Up next | 0% |
  | S01E06 · Hide and Seek | 54 min · 2.0 GB | 4K | — | 0% |
  | S01E07 · Defiant Jazz | 51 min · 4.6 GB | 4K | — | 0% |
- Long-press still enters multi-select (canvas note).

### 4.6 ⋮ bottom sheet (shown on "⋮ menu — video" with S01E04 and "⋮ menu — folder" with Season 2)
- Scrim button (tap closes). Sheet: `--card`, top radius 20, pad 8 top / 20 bottom.
- Handle 36×4 r2 `--divider`, centred, mb 10.
- Header pad 4 20 12, bottom border divider, gap 12: thumb 56×32 r8 (`#1B2A3D` video / `--accent-soft` folder); name 15/700 ellipsized; meta 12 `--text2` (video: "1080p · 17 min left · 1.8 GB"; folder: "10 videos · 21.4 GB").
- Actions list pad-top 6. Each: 46h, pad 0 20, gap 16, icon 22 `--accent-fg`, label 15 `--text`. Divider (1px, margin 6 20) before items marked ┄.
- **Video actions**:
  1. Play — label becomes **"Resume from 38:12"** when item has Resume
  2. Play from start (replay icon)
  3. Mark as watched / **Mark as unwatched** if already watched (check-circle icon)
  4. ┄ Copy to…
  5. Move to…
  6. Rename (pencil)
  7. Details (info)
  8. ┄ **Delete** — icon + text `#D32F2F`
- **Folder actions**: Open · Play all · Add to Favorite (star) · ┄ Copy to… · Move to… · Rename · Details · ┄ Delete.
- Targets: Play/Resume/Play all → Player; Copy/Move → Copy picker; Rename → Rename dialog; Details → Details; Delete → Delete confirm.

### 4.7 Folder — grid view
- Header: "Movies 4K" / "NAS-Home › Movies 4K · 42 videos"; Search; **List** toggle → list view.
- Grid 2 columns, gap 12, pad 8/16. Tile: card + divider, r16, clip. Top 16:9 `#1B2A3D` (tap → Player), res badge (right 6, bottom 8), 3px progress. Below pad 8 2 8 10: name 14/700 lh 1.3 ellipsized + sub 12; ⋮ 36×40 icon 20.
- Data: Arrival (2016) 1 h 56 min 4K 100% · Blade Runner 2049 2 h 44 min 4K 35% · Dune: Part Two 2 h 46 min 4K 0% · Interstellar (2014) 2 h 49 min 4K 100% · Oppenheimer (2023) 3 h 0 min 4K 0% · Past Lives (2023) 1 h 46 min 1080p 0% · Sicario (2015) 2 h 1 min 1440p 12% · The Batman (2022) 2 h 56 min 4K 0%.

### 4.8 Multi-select
- Header bg `--card`, bottom border, pad 14 12 10, gap 8: **Close (X)** 44 → exit; "3 selected" 18/700; **Select all** pill (36h, `--accent-soft`, 13/700 `--accent-ink`).
- Rows pad 8 12 8 8, r16, gap 12. Selected: bg `--accent-soft`, border 1px `--accent-fg`, check-circle 26 (`--accent-fg` disc + white tick). Unselected: card + divider, empty circle 22 with 2px `--off` border.
- Data: E01–E03 selected; E04 (55 min · 1.8 GB), E05, E06 4K, E07 4K unselected.
- **Action bar** (bottom, `--card`, top border, pad 8 8 20, 4 equal columns; icon 24 + label 12/500 gap 4): **Copy** · **Move** · **Watched** · **Delete** (`#D32F2F`).

### 4.9 All videos + search
- Header pad 20 16 8, gap 12: "All videos" 24/700.
- **Search field**: 44h, r22, card + divider, pad 0 14, search icon 20 `--text2`, input 15/400, placeholder "Search videos by name" (shown with value "sev").
- **Filter chips** (gap 8): 32h, r16, 13/700. Selected: `--accent` fill, `--on-accent` text, no border. Others: `--card` + 1px divider, `--text`. Chips: **All** (selected) · 4K · Unwatched · In progress.
- Result count "18 results in 2 folders" 12 `--text2` (margin 4 16 8).
- Rows like folder rows (thumb tap → Player, sub ellipsized), ⋮ → menu:
  S01E04 · Crossing (Severance · NAS-Home, 1080p) · S01E05 · The You You Are (1080p) · S01E06 · Hide and Seek (4K) · S01E07 · Defiant Jazz (4K) · S02E01 · Hello, Ms. Cobel (Severance › Season 2, 4K) · S02E02 · Goodbye, Mrs. Selvig (4K) · S02E03 · Who Is Alive? (4K).
- Bottom nav, Videos active.

### 4.10 Details
- Header Back (→ Browser) + "Details".
- Main pad 6/16, gap 14.
- Hero 188 tall r18 `#1B2A3D`, centred play ring 56 (2px white, `rgba(0,0,0,0.2)`) → Player; bottom 4px track + 62% accent.
- "S01E04 · Crossing.mkv" 18/700 lh 1.3; "Stopped at 38:12 of 55:04 · 17 min left" 13 `--text2`.
- Info card (`<dl>`), r18, pad 4 16. Rows pad 9 0, divider between; key col 108 wide 13 `--text2`; value 13/500, wraps anywhere.
  | Key | Value |
  |---|---|
  | Location | smb://NAS-Home/TV/Severance |
  | Size | 1.84 GB |
  | Duration | 55 min 04 s |
  | Resolution | 1920 × 1080 (1080p) |
  | Video | HEVC · 10-bit · 23.976 fps |
  | Audio | 2 tracks · English 5.1, Japanese 2.0 |
  | Subtitles | English, Spanish (embedded) |
  | Modified | 12 Mar 2026, 21:40 |
  | Remembered | Audio: English 5.1 · Subtitles: English |

### 4.11 Rename (dialog over folder list)
- Scrim, dialog centred with 24 side padding: `--card`, r24, pad 24 20 16.
- "Rename" 20/700. Field label "File name" 13/500 (mt 18). Box 50h, **2px `--accent-fg`** border (focused), r14, pad 0 12: input 15 "S01E04 · Crossing" + fixed suffix ".mkv" 15 `--text2` (not editable).
- Help 12 `--text2` mt 8: "The extension stays the same. Resume position and track picks move with the file."
- Buttons right-aligned, gap 8, mt 20, 44h r22 15/700: **Cancel** (text, `--text`) · **Rename** (`--accent` / `--on-accent`, pad 0 22).

### 4.12 Delete confirm (alert dialog)
- Same dialog frame. Icon circle 48 `--red-soft` with trash 24 `#D32F2F`.
- "Delete this file?" 20/700 (mt 16).
- Body 14 lh 1.45 `--text2`: "“S01E04 · Crossing.mkv” (1.84 GB) will be permanently deleted from NAS-Home. This can’t be undone."
- Stacked full-width buttons, gap 8, mt 22, 48h r24 15/700: **Delete** (`#D32F2F` fill, white) · **Cancel** (`--muted`, `--text`).

### 4.13 Copy to — choose folder
- Header: **X** (Cancel copy) + "Copy to…" / "3 items · 6.0 GB".
- **Storage tabs** (segmented): margin 6 16 0, pad 4, track `--divider`, r14, gap 4. Each 36h r10 13px; selected bg `--card` weight 700, others transparent 500. Tabs: **Internal** · NAS-Home · USB. (Title says "Move to…" when moving.)
- Breadcrumb 13 `--text2` pad 14 16 8: Phone › Movies › **TV** (current 700 `--text`).
- Folder card (fills space, margin 0 16, r18): first row **New folder** button (56h, folder-add icon 24, 15/700 `--accent-ink`). Folder rows 56h, divider below, gap 14: folder icon 24 `--accent-fg`, name 15/500, sub 12, chevron 20 → opens folder.
  Anime (4 folders) · Documentaries (12 videos) · Severance (Empty) · Shows 2025 (3 folders) · The Bear (2 folders) · Downloads (8 files).
- Footer pad 14 16 24: "Free space here: 41.2 GB" 12 centred → **Copy here** primary (→ progress).

### 4.14 Copy progress + name conflict
- Scrim over folder list.
- **Conflict dialog** (alertdialog, left/right 24, top 150, r24, pad 22 20 16):
  - "A file with this name already exists" 18/700 lh 1.3
  - "“S01E02 · Half Loop.mkv” already exists in Phone › Movies › TV. Overwrite it, or keep both?" 14 lh 1.45
  - Checkbox 20 (`--accent-fg`) "Apply to all (2 more)" 14 (mt 14)
  - Buttons stacked gap 8 (mt 18): **Keep both (Half Loop (1).mkv)** 46h r23 `--accent` · **Overwrite** 46h `--accent-soft`/`--accent-ink` · **Skip this file** 44h text 15/500 `--text2`.
- **Progress sheet** (bottom, `--card`, top r20, pad 18 20 24):
  - Row: icon tile 40 (copy icon) · "Copying 3 items" 15/700 + "Now: S01E02 · Half Loop.mkv · 2 of 3" 12 ellipsized · "46%" 15/700 `--accent-ink`.
  - Progress bar 6h r3, track `--divider`, fill `--accent` 46% (mt 14).
  - Row 12 `--text2` (mt 8): "2.8 GB of 6.0 GB · 64 MB/s" ⟷ "About 50 s left".
  - Buttons side by side gap 8 (mt 16), 44h r22 14/700: **Cancel** (`--muted`) · **Hide** (`--accent-soft`/`--accent-ink`).
  - "Keeps going in the background, even with the screen off." 12 centred (mt 10).

### 4.15 Video player (landscape 844×390, always dark)
- Top scrim 110, bottom scrim 150.
- **Top bar** pad 12 16, gap 6: Back 44 (→ folder) · title "S01E04 · Crossing" 16/700 + "Severance · 1080p HEVC" 12 `#CCCCCC` · **Subtitles** (outlined CC icon, stroke 2) · **Audio tracks** (music note) · **More ⋮** — all 44×44, icon 24 white; first three open the tracks panel.
- **Centre** (top 145, gap 56): **Back 10 s** (52 button, 40 replay icon with "10" 6.4/700 inside) · **Pause** 72 circle, 2px white border, `rgba(0,0,0,0.2)`, icon 34 · **Forward 10 s** (mirrored icon).
- **Bottom** pad 0 24 14:
  - Seek row gap 14, 13/500: "38:12" · bar 4h r2 (track white 30%, buffered 84% white 45%, played 69% `#0084FF`, thumb 18 `#0084FF` + 2px white ring) · "-16:52".
  - Tools row (mt 8, gap 4): 40h ghost buttons r20, icon 22 + optional 13/500 text: **Lock controls** (lock) · **Aspect ratio "Fit"** · **Playback speed "1.0×"** · **Sleep timer** (clock) · spacer · **Next episode** pill (36h r18, white 16%, skip-next 20, 13/700).

### 4.16 Audio & subtitles panel (landscape, over player)
- Scrim `rgba(0,0,0,0.5)` (tap → close). Panel right-aligned: top/right/bottom 12, width 500, `#1E1E22`, r16, pad 18 20, two columns gap 20.
- Column heading 13/700 `#AAAAAA` ls 0.4 (mb 10). Rows: toggle buttons min 44h, pad 6 10, r12, gap 10; 18-wide check column (✓ 15/700); name 14/500; sub 12 `#AAAAAA`. Selected: bg `rgba(0,132,255,0.18)`, text `#4DA3FF`.
- **AUDIO**: ✓ English (5.1 · E-AC3) · Japanese (2.0 · AAC) · Commentary (2.0 · AAC) · Disable track. Note: "Your pick carries to the next episodes in this folder."
- **SUBTITLES**: ✓ English (Embedded · SRT) · Spanish (Embedded · SRT) · Add subtitle file… (From this folder) · Off. Note: "Remembered per file and per folder."
- Notes pinned at the bottom of each column, 12 lh 1.4 `#AAAAAA`.

### 4.17 Audio player (portrait, always dark)
- Bg `#18191A`, pad 0 24 24.
- Header 64h (margin 0 -12): Back 44 · "Now playing" 13/700 `#B0B3B8` · More ⋮ 44 (→ menu).
- **Album art** picture slot 296×296, r20, `#1B2A3D`, centred (placeholder label "Album art" 13 `#4DA3FF`).
- "Weightless" 22/700 (mt 24); "Marconi Union · Ambient Transmissions" 14 `#B0B3B8`.
- Seek (mt 22): 4h track `#3A3B3C`, fill 41% `#0084FF`, thumb 18 with white ring; times "3:24" / "8:10" 12 `#B0B3B8`.
- Controls (mt 12, gap 28): **Previous** 52 (icon 32) · **Pause** 72 circle `#0084FF` (white icon 34) · **Next** 52.
- **Up next in this folder** card (mt 20, `#242526`, r18, pad 10 0, fills rest): heading 13/700 `#B0B3B8`; rows 40h pad 0 16 gap 12: number 13/700 (18 wide), name 14/500 ellipsized, length 12 `#B0B3B8`. Current row `#4DA3FF`.
  1 Weightless 8:10 (current) · 2 Sleepless 6:02 · 3 Flylight 5:48.

### 4.18 Settings
- Header pad 20 16 10: "Settings" 24/700.
- Main pad 0 16, section gap 14; group heading 13/700 `--text2` (margin 0 4), gap 6 to card.
- **Appearance** card (pad 8 8 8 16, r16): "Theme" 15 + segmented control (track `--muted`, pad 3, r12, gap 4; buttons 32h r9 pad 0 14 13px; selected `--card` bg 700 `--text`, others 500 `--text2`): **White** · Dark · System.
- Other groups: card r16, rows min 48h pad 6 14 6 16, 1px divider between; label 15 (+ optional note 12 `--text2`). Right side either value 14 `--text2` + chevron 18, or a **switch** (44×26 r13; track `--accent-fg` ON / `--off` OFF; knob 20 `--card` at left 21 ON / 3 OFF).
  - **Playback**: Hardware acceleration › Automatic · Audio & subtitle language › English · Subtitle size › Medium · Screen orientation › Automatic
  - **Library**: Playback history [ON] (note "Resume and Up next") · Show hidden media folders [OFF]
  - **Network & more**: Prefer SMB 1 [OFF] (note "For old servers") · Permissions & setup › · Advanced › · About NexPlayer › 4.0.3
- Bottom nav, Settings active.

### 4.19 About
- Header Back (→ Settings) + "About".
- Main pad 20 16, gap 20. Centred: icon 80 r20 · "NexPlayer" 22/700 (mt 16) · "Version 4.0.3 (43)" 13 `--text2` · blurb 14 lh 1.5 max-width 310 (mt 14): "Powered by VLC (libVLC) — all VLC codecs, subtitles and network playback included."
- Link card r16: rows 52h pad 0 14 0 16, gap 14: label 15 · value 13 `--text2` · chevron 18.
  What’s new › 4.0.3 · Check for updates › · Open-source licenses › · Share debug log › vlc.log
- Footer 12 centred pad 0 24 28: "Made for movies and series on your home server."

---

## 5. Navigation map (from the prototype links)

```
Welcome ─Continue→ Permissions ─Continue→ Add SMB server ─Connect / server row→ Folder
                        └─Skip for now→ Home
Home: Search → All videos · Continue card → Player · Favorite/See all → Folder
      Browsing tiles → Folder (Add server → Add SMB server) · Recently added → Player
Tabs: Home · Videos (All videos) · Network (Folder) · Settings
Folder: Back → Home · Search → All videos · Grid ⇄ List · Up next pill → Player
        row → Player · ⋮ → sheet · long-press → Multi-select
Sheet: Play/Resume/Play from start/Play all → Player · Copy/Move → Copy picker
       Rename → Rename dialog · Details → Details · Delete → Delete confirm
Multi-select: X → Folder · Copy/Move → Copy picker · Delete → Delete confirm
Copy picker: X → Folder · Copy here → Copy progress (conflict dialog) → Folder
Player: Back → Folder · Subtitles/Audio/More → Tracks panel (tap outside → Player)
Settings: About NexPlayer → About (Back → Settings)
```

---

## 6. Canvas sticky note (spec text)
> New: every video and folder row gets a ⋮ button. It opens a bottom sheet with Play, Resume / Play from start, Favorites, Mark watched, Copy to, Move to, Rename, Share, Details and Delete. Long-press still enters multi-select.

⚠ The drawn sheets have **no Share** and the video sheet has **no Favorites**. Decide whether to follow the note or the drawing.

---

## 7. Known gaps / open points in the design
1. Accent text contrast in White: `--accent-fg` #0084FF on white ≈ 3.6:1 (links, active tab label, Continue button text). Use `--accent-ink` for text.
2. Resume badge and Delete red are fixed colours, so they don't follow Dark/Dimm.
3. Player / tracks / audio player ignore Dimm (stay blue).
4. Settings theme switch offers White / Dark / **System** but the app has White / Dark / **Dimm**.
5. "Favorite" (Home, sheet) vs "Favorites" (note); "organised" (UK) vs "Favorite" (US).
6. Recently added rows are 40 tall (< 44 touch target).
7. Selection list shows E04 as "55 min · 1.8 GB" while the folder list says "17 min left · 1.8 GB" (mock data mismatch).
8. Grid ⋮ is 36×40 (< 44).

---

## Appendix A — icon paths (24×24 viewBox, Material filled)
Use as `android:pathData` in vector drawables. Other inline icons (close X, chevron, check-circle, lock, aspect, speed, timer, skip prev/next, pause, music, CC outline, folder-add, copy) are already in the app as vector drawables (`res/drawable/ic_*.xml`).

```
add: 'M12,2C6.48,2 2,6.48 2,12s4.48,10 10,10 10,-4.48 10,-10S17.52,2 12,2zM17,13h-4v4h-2v-4H7v-2h4V7h2v4h4v2z'
back: 'M20 11H7.83l5.59-5.59L12 4l-8 8 8 8 1.41-1.41L7.83 13H20v-2z'
copy: 'M16 1H4c-1.1 0-2 .9-2 2v14h2V3h12V1zm3 4H8c-1.1 0-2 .9-2 2v14c0 1.1.9 2 2 2h11c1.1 0 2-.9 2-2V7c0-1.1-.9-2-2-2zm0 16H8V7h11v14z'
del: 'M6 19c0 1.1.9 2 2 2h8c1.1 0 2-.9 2-2V7H6v12zM19 4h-3.5l-1-1h-5l-1 1H5v2h14V4z'
done: 'M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm-2 15-5-5 1.41-1.41L10 14.17l7.59-7.59L19 8l-9 9z'
edit: 'M3 17.25V21h3.75L17.81 9.94l-3.75-3.75L3 17.25zM20.71 7.04a1 1 0 0 0 0-1.41l-2.34-2.34a1 1 0 0 0-1.41 0l-1.83 1.83 3.75 3.75 1.83-1.83z'
folder: 'M10 4H4c-1.1 0-2 .9-2 2v12c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V8c0-1.1-.9-2-2-2h-8l-2-2z'
grid: 'M4 11h5V5H4v6zm0 7h5v-6H4v6zm6 0h5v-6h-5v6zm6 0h5v-6h-5v6zm-6-7h5V5h-5v6zm6-6v6h5V5h-5z'
home: 'M10 20v-6h4v6h5v-8h3L12 3 2 12h3v8z'
info: 'M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm1 15h-2v-6h2v6zm0-8h-2V7h2v2z'
list: 'M3 13h2v-2H3v2zm0 4h2v-2H3v2zm0-8h2V7H3v2zm4 4h14v-2H7v2zm0 4h14v-2H7v2zM7 7v2h14V7H7z'
more: 'M12,8c1.1,0 2,-0.9 2,-2s-0.9,-2 -2,-2 -2,0.9 -2,2 0.9,2 2,2zm0,2c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2zm0,6c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2z'
move: 'M20 6h-8l-2-2H4c-1.1 0-1.99.9-1.99 2L2 18c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V8c0-1.1-.9-2-2-2zm-6 12v-3h-4v-4h4V8l5 5-5 5z'
movie: 'M18 4l2 4h-3l-2-4h-2l2 4h-3l-2-4H8l2 4H7L5 4H4c-1.1 0-1.99.9-1.99 2L2 18c0 1.1.9 2 2 2h16c1.1 0 2-.9 2-2V4h-4z'
play: 'M8 5v14l11-7z'
replay: 'M12 5V1L7 6l5 5V7c3.31 0 6 2.69 6 6s-2.69 6-6 6-6-2.69-6-6H4c0 4.42 3.58 8 8 8s8-3.58 8-8-3.58-8-8-8z'
search: 'M15.5 14h-.79l-.28-.27A6.47 6.47 0 0 0 16 9.5 6.5 6.5 0 1 0 9.5 16c1.61 0 3.09-.59 4.23-1.57l.27.28v.79l5 4.99L20.49 19l-4.99-5zm-6 0C7.01 14 5 11.99 5 9.5S7.01 5 9.5 5 14 7.01 14 9.5 11.99 14 9.5 14z'
server: 'M4,4h16c1.1,0 2,0.9 2,2v3c0,1.1 -0.9,2 -2,2H4c-1.1,0 -2,-0.9 -2,-2V6c0,-1.1 0.9,-2 2,-2zM6.5,7.5a1.25,1.25 0 1,0 0,2.5a1.25,1.25 0 1,0 0,-2.5zM4,13h16c1.1,0 2,0.9 2,2v3c0,1.1 -0.9,2 -2,2H4c-1.1,0 -2,-0.9 -2,-2v-3c0,-1.1 0.9,-2 2,-2zM6.5,16.5a1.25,1.25 0 1,0 0,2.5a1.25,1.25 0 1,0 0,-2.5z'
sort: 'M3 18h6v-2H3v2zM3 6v2h18V6H3zm0 7h12v-2H3v2z'
star: 'M12,17.27L18.18,21l-1.64,-7.03L22,9.24l-7.19,-0.61L12,2 9.19,8.63 2,9.24l5.46,4.73L5.82,21z'
storage: 'M17,1.01L7,1c-1.1,0 -2,0.9 -2,2v18c0,1.1 0.9,2 2,2h10c1.1,0 2,-0.9 2,-2V3c0,-1.1 -0.9,-1.99 -2,-1.99zM17,19H7V5h10v14z'
tune: 'M19.14,12.94c0.04,-0.3 0.06,-0.61 0.06,-0.94 0,-0.32 -0.02,-0.64 -0.07,-0.94l2.03,-1.58c0.18,-0.14 0.23,-0.41 0.12,-0.61l-1.92,-3.32c-0.12,-0.22 -0.37,-0.29 -0.59,-0.22l-2.39,0.96c-0.5,-0.38 -1.03,-0.7 -1.62,-0.94L14.4,2.81c-0.04,-0.24 -0.24,-0.41 -0.48,-0.41h-3.84c-0.24,0 -0.43,0.17 -0.47,0.41L9.25,5.35C8.66,5.59 8.12,5.92 7.63,6.29L5.24,5.33c-0.22,-0.08 -0.47,0 -0.59,0.22L2.74,8.87C2.62,9.08 2.66,9.34 2.86,9.48l2.03,1.58C4.84,11.36 4.8,11.69 4.8,12s0.02,0.64 0.07,0.94l-2.03,1.58c-0.18,0.14 -0.23,0.41 -0.12,0.61l1.92,3.32c0.12,0.22 0.37,0.29 0.59,0.22l2.39,-0.96c0.5,0.38 1.03,0.7 1.62,0.94l0.36,2.54c0.05,0.24 0.24,0.41 0.48,0.41h3.84c0.24,0 0.44,-0.17 0.47,-0.41l0.36,-2.54c0.59,-0.24 1.13,-0.56 1.62,-0.94l2.39,0.96c0.22,0.08 0.47,0 0.59,-0.22l1.92,-3.32c0.12,-0.22 0.07,-0.47 -0.12,-0.61L19.14,12.94zM12,15.6c-1.98,0 -3.6,-1.62 -3.6,-3.6s1.62,-3.6 3.6,-3.6 3.6,1.62 3.6,3.6 -1.62,3.6 -3.6,3.6z'
usb: 'M15 7v4h1v2h-3V5h2l-3-4-3 4h2v8H8v-2.07c.7-.37 1.2-1.08 1.2-1.93 0-1.21-.99-2.2-2.2-2.2S4.8 7.79 4.8 9c0 .85.5 1.56 1.2 1.93V13c0 1.11.89 2 2 2h3v3.05c-.71.37-1.2 1.1-1.2 1.95a2.2 2.2 0 0 0 4.4 0c0-.85-.49-1.58-1.2-1.95V15h3c1.11 0 2-.89 2-2v-2h1V7h-4z'
```
