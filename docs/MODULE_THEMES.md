# Module themes — maker spec (host 5.0.16-test)

A Themes module defines a theme generically through
`ModuleHost.ThemeSpec.Builder`; the host applies it. The maker
chooses everything below; anything left unset keeps the host
default. Assets are named files inside the module's own signed
`.nx` (`assets/<name>`); a named-but-missing asset refuses the
whole theme rather than applying half of it.

```java
new ModuleHost.ThemeSpec.Builder(themeId, name, palette)
    .wallpaper("wallpaper.jpg")   // replaces the solid page
    .accent("cloud.png")          // optional accent artwork
    .cornerRadiusDp(22)
    .mode(ModuleHost.ThemeSpec.MODE_BLUR)   // or MODE_SOLID
    .blurIntensity(65)            // 0..100, blur mode only
    .refreshIcon("shuriken.png")  // optional icon slots
    .navModulesIcon("cloud.png")
    // .navHomeIcon(...) .navVideosIcon(...) .navNetworkIcon(...)
    // .navSettingsIcon(...) — each optional, "" = host icon
    .launcherAlias(ModuleHost.ThemeSpec.LAUNCHER_SHURIKEN)
    .build();
```

The pre-5.0.16 `ThemeSpec` constructor still works (blur mode,
intensity 35, no icon slots, default launcher), so installed
theme modules need no rebuild.

## What the host does with it

- **Colours**: the nine palette roles drive text, cards, nav,
  controls and the player accent tint. A contrast guard raises
  text roles to ≥4.5:1 (secondary/focus ≥3:1) before storing —
  a theme can be wild, never unreadable.
- **Wallpaper** replaces the solid page colour on every themed
  screen (center-crop, sampled decode so a huge asset cannot
  OOM the host). The player keeps its black background.
- **Blur mode**: a blurred copy of the wallpaper sits over the
  sharp one — real `RenderEffect` blur of the wallpaper layer
  on API 31+, a precomputed box-blurred bitmap below that (or
  if RenderEffect fails). Intensity 0 = sharp picture,
  near-opaque cards; 100 = fully frosted picture, glassiest
  cards. Folder/file cards, rows (including RecyclerView rows
  as they scroll in), panels and the bottom-nav pill become
  glassy frosted translucent surfaces; card alpha is raised
  automatically whenever it would drop text under the contrast
  floor.
- **Solid mode**: wallpaper stays sharp, cards/nav are opaque
  palette surface, no blur layer. Intensity is ignored.
- **Icon slots**: `refreshIcon` replaces the refresh glyph
  where the host controls it (Home header, SMB-setup scan
  spinner; spinning behaviour unchanged). Nav slots replace
  bottom-nav tab icons; maker artwork is shown untinted,
  inactive tabs dim instead of tinting. Unfilled slots keep
  host icons.
- **Remove / delete**: removing the theme, picking a built-in
  theme in Settings, or deleting the Themes module restores the
  previous host theme **and** the default launcher icon.
  Applied themes and installed modules survive app updates
  (state in private `files/module-theme`, excluded from
  backup); startup reconciles the launcher alias after updates.

## Launcher icon — the honest limit

Android launcher icons must be resources inside the APK, so a
`.nx` can **never** supply its own launcher bitmap. The host
predeclares generic activity-alias slots with host-drawn icon
resources (adaptive-icon vectors on API 26+, PNGs below):

| `launcherAlias` | Alias | Icon |
|---|---|---|
| `default` | `.LauncherDefault` | normal NexPlayer icon |
| `shuriken` | `.LauncherShuriken` | host-drawn shuriken |
| `cloud` | `.LauncherCloud` | host-drawn red cloud |

The theme only *choices* among these slots. Exactly one alias
is enabled at a time (chosen one enabled first, then the rest
disabled, `DONT_KILL_APP` so switching never kills the player;
some launchers refresh the icon with a delay). A new launcher
shape needs a host update adding a slot — that is an Android
platform limit, not a NexPlayer choice.

## Akatsuki (reference maker)

`modules-src/themes/`, packed by `tools/pack-themes-nx.sh` as
`akatsuki-theme-1.0.1.nx`: blur mode at intensity 65, red-moon
wallpaper, shuriken refresh icon, cloud Modules-tab icon,
shuriken launcher slot, other nav tabs keep host icons.
Artwork is personal-use fan art inside that `.nx` only.

## NexPlayer Theme — neutral builder (5.0.18-test)

`modules-src/nexplayertheme/`, packed by
`tools/pack-nexplayertheme-nx.sh` as `nexplayer-theme-1.0.0.nx`.
Nothing is preloaded: no wallpaper, no icons. The user loads
their own images (wallpaper, header logo, refresh, every nav
tab) through the host `pickImage` slot and applies them via
`applyUserTheme(spec, assets)`; the host validates magic
bytes, decodable bounds and size/dimension caps, and
contrast-guards palette + nav colour before storing. Options:
palette variants + per-role colours (background/cards/text/
secondary/accent/focus/border/nav), blur|solid, blur intensity
and style (frost|soft|deep), refresh invert, drawer alias
choice, realtime mock-Home preview, Apply/Remove/Save preset/
Reset. Draft lives in `files/nexplayer-theme/` (backup
excluded). Drawer icon changes only while the applied theme
from the loaded module is active; remove/delete restores the
previous theme and default drawer icon. User images apply
in-app; the drawer bitmap remains a host alias slot (above).
