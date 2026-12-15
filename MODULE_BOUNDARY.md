# NexPlayer Module Boundary (.nx)

Modules load separately as `.nx` files. Main player code without
the module section stays intact; modules are isolated and contact
the main app only through the contract. Phone only.

Actual modules: **Private Vault** and **NexPlayer Theme**
(neutral theme builder, nothing preloaded). No other module is
bundled or preloaded.

## .nx package

Zip with: `manifest.json`, `classes.dex`, optional
`icon.png`/`banner.png` artwork, optional signed
`assets/<name>` entries (each <=4MiB, total <=8MiB), `publickey.der`
(author RSA key), `signature.bin` (SHA256withRSA over
manifest+dex+icon+banner+assets in sorted bare-name order;
artwork/asset-free packages keep the legacy manifest+dex
signature so installed modules still verify). Manifest may
declare `"accent": "#RRGGBB"`. Artwork is PNG-validated
(icon <=512KiB/1024px, banner <=2MiB/2048px) and signed, so the
header image shown is author-approved. Modules page cards:
round module image header, name/version/author/description,
frosted blurred-artwork pill, whole card click opens, only
trash Delete pill, no Open pill/toggle. Verified on install and
every load; tamper or wrong contract version is refused.
Author fingerprint pinned per module id — updates must match
the key. Official fingerprint pinned in ModuleLoader; other
authors get a community warning screen (author, permissions,
key fingerprint).

## Layout

- Host: player/browser/SMB client, BottomNav + Modules toggle,
  Modules screen (+ add, installed list, delete), ModuleLoader,
  ModuleScreenActivity proxy, HostBridge, Settings toggle guard
  (off only when zero modules installed).
- Contract `modules.host`: ModuleHost v1, NexModule entry,
  NxPackage verifier, ModuleRegistry slot hooks.
- Vault module source: `modules-src/vault/` — NOT in the APK.
  Pack with `tools/pack-vault-nx.sh` -> `../vault-<version>.nx`.
- NexPlayer Theme source: `modules-src/nexplayertheme/` — NOT
  in the APK. Pack with `tools/pack-nexplayertheme-nx.sh` ->
  `../nexplayer-theme-<version>.nx`.
- Signing private key: `../module-keys/` (outside source).

## Loading / deleting

Install: + picker or .nx open-with -> verify -> warning ->
private `files/modules/<id>.nx` read-only -> DexClassLoader
(parent = app loader, contract types shared) -> live.
Replacing a loaded module needs app restart to load new code.
Modules-enable popup Visit repo opens
https://github.com/BlankNameUser/NexPlayerModules.
Bottom nav hides inside a module page and slides back on return.
.nx open-with with the Modules toggle off shows an enable
message and installs nothing.

Delete: module `removalPrompt` + `onRemove` hook first (Vault
restores all files to original places; Theme restores the
previous host theme); failure keeps module + files; success
deletes the .nx. Vault data (`files/vault`, Keystore alias)
stays in host private storage, so reinstalling vault.nx sees
existing vault files. Installed modules, module data and
settings survive app updates (same package/signer).

Host/module split: APK is bridge/host only (loader, slots,
card, delete, theme engine). Module icon/banner/internal UI
colours live inside the .nx only. Host palette contract
(ModuleHost.Palette, resolved fresh every open) lets a module
match the active White/Dark/Dimm or applied module theme;
community makers may ignore it.

## Contract services (v1, additive)

Palette, signed module assets, module themes
(applyModuleTheme/clearModuleTheme/activeModuleThemeId),
user-loaded theme artwork (pickImage + applyUserTheme /
applyUserThemeDetailed by SLOT_* key: wallpaper, accent,
header, refresh, nav tabs — host validates/downscales and
contrast-guards before storing in `files/module-theme`,
backup-excluded), Modules nav attach/enabled, play-for-me,
media/folder/image pickers, network state, per-module
foreground service proxy (notification with Stop, wake/Wi-Fi
locks, auto-off, Wi-Fi change/loss stop; loader delete
force-stops the slot first), biometric gate.

Themes never change the app drawer icon: there is no drawer
slot, no launcher-alias choice, and no pinned-shortcut
substitute. The ThemeSpec `launcherAlias` field/builder/
normaliser remain only as a no-op compatibility shim so
already-installed theme modules built against earlier
contract revisions still load; every value normalises to
default and nothing is applied.

## NexPlayer Theme (neutral builder)

Nothing preloaded: no wallpaper, no icons. The user loads
their own images (wallpaper, header logo, refresh, every nav
tab) and chooses palette variants + per-role colours,
blur|solid, blur intensity and style (frost|soft|deep),
corner radius, refresh invert, nav colour, with a realtime
mock-Home preview. Apply/Remove/Save preset/Load preset/
Reset draft. Draft in `files/nexplayer-theme/`
(backup-excluded). Blur mapping is perceptual
(radius 30dp x intensity^1.5, style scales radius only,
blurred layer opaque above 0, light style-independent scrim)
so under-100 intensities keep the wallpaper subject/colours.
Themed header bars inset symmetrically with the list cards;
full-screen roots stay transparent over the wallpaper.
See `docs/MODULE_THEMES.md`.
