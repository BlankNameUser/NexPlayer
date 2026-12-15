# Module themes — maker spec

A theme module defines a theme generically through
`ModuleHost.ThemeSpec.Builder`; the host applies it. The maker
chooses everything below; anything left unset keeps the host
default. Assets are named files inside the module's own signed
`.nx` (`assets/<name>`); a named-but-missing asset refuses the
whole theme rather than applying half of it.

```java
new ModuleHost.ThemeSpec.Builder(themeId, name, palette)
    .wallpaper("wallpaper.jpg")   // replaces the solid page
    .accent("accent.png")         // optional accent artwork
    .cornerRadiusDp(22)
    .mode(ModuleHost.ThemeSpec.MODE_BLUR)   // or MODE_SOLID
    .blurIntensity(65)            // 0..100, blur mode only
    .blurStyle(ModuleHost.ThemeSpec.BLUR_FROST) // frost|soft|deep
    .headerIcon("header.png")     // optional in-app icon slots
    .refreshIcon("refresh.png")
    .refreshInvert(false)
    .navModulesIcon("modules.png")
    // .navHomeIcon(...) .navVideosIcon(...) .navNetworkIcon(...)
    // .navSettingsIcon(...) — each optional, "" = host icon
    .navColor(0)                  // 0 = palette surface
    .build();
```

The original `ThemeSpec` constructor still works (blur mode,
intensity 35, no icon slots), so installed theme modules need
no rebuild. Themes never change the app drawer icon; there is
no drawer/launcher slot to choose.

## What the host does with it

- **Colours**: the nine palette roles drive text, cards, nav,
  controls and the player accent tint. A contrast guard raises
  text roles to ≥4.5:1 (secondary/focus ≥3:1) before storing —
  a theme can be wild, never unreadable.
- **Wallpaper** replaces the solid page colour on every themed
  screen (center-crop, sampled decode so a huge asset cannot
  OOM the host). Full-screen roots stay transparent over it;
  header bars inset symmetrically with the list cards. The
  player keeps its black background.
- **Blur mode**: a blurred copy of the wallpaper sits over the
  sharp one — real `RenderEffect` blur of the wallpaper layer
  on API 31+, a precomputed box-blurred bitmap below that (or
  if RenderEffect fails). Radius is perceptual
  (30dp x intensity^1.5; style scales radius only: soft 0.65,
  deep 1.35), the blurred layer is opaque above intensity 0,
  and the scrim stays light, so under-100 intensities keep the
  wallpaper subject and colours. Intensity 0 = sharp picture;
  100 = heavily frosted picture. Folder/file cards, rows
  (including RecyclerView rows as they scroll in), panels and
  the bottom-nav pill become glassy frosted translucent
  surfaces; card alpha is raised automatically whenever it
  would drop text under the contrast floor.
- **Solid mode**: wallpaper stays sharp, cards/nav are opaque
  palette surface, no blur layer. Intensity is ignored.
- **Icon slots**: header logo, refresh glyph (spinning
  behaviour unchanged) and bottom-nav tab icons can be
  replaced in-app; maker artwork is shown untinted, inactive
  tabs dim instead of tinting. Unfilled slots keep host icons.
- **Remove / delete**: removing the theme, picking a built-in
  theme in Settings, or deleting the module restores the
  previous host theme. Applied themes and installed modules
  survive app updates (state in private `files/module-theme`,
  excluded from backup).

## NexPlayer Theme — neutral builder

`modules-src/nexplayertheme/`, packed by
`tools/pack-nexplayertheme-nx.sh`. Nothing is preloaded: no
wallpaper, no icons. The user loads their own images
(wallpaper, header logo, refresh, every nav tab) through the
host `pickImage` slot and applies them via
`applyUserTheme(spec, assets)`; the host validates magic
bytes, decodable bounds and size/dimension caps, downscales
oversized images instead of refusing the whole theme, names
the failing image on error, and contrast-guards palette +
nav colour before storing. Options: palette variants +
per-role colours (background/cards/text/secondary/accent/
focus/border/nav), blur|solid, blur intensity and style,
corner radius, refresh invert, realtime mock-Home preview,
Apply/Remove/Save preset/Load preset/Reset. Draft lives in
`files/nexplayer-theme/` (backup excluded).
