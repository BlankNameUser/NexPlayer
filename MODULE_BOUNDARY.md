# NexPlayer Module Boundary (.nx, implemented 5.0.9-test)

Modules load separately as `.nx` files. Main player code without
the module section stays intact; modules contact the main app
only through the contract. That boundary is a contract, not a
sandbox: a module runs in the app's process with its permissions
(VAPT residual R16), which is why non-official keys get the
community warning screen.

## .nx package
Zip with: `manifest.json`, `classes.dex`, optional
`icon.png`/`banner.png` artwork, `publickey.der` (author RSA
key), `signature.bin` (SHA256withRSA over
manifest+dex+icon+banner; artwork-free packages keep the
legacy manifest+dex signature so installed modules still
verify). Optional `signature-v2.bin` (Dec 2026) signs every
entry's name, length and SHA-256; when present it decides, and
`"signing": 2` in the manifest makes it mandatory. All packages
are also shape-checked (dex size/checksum, PNG ends at IEND,
JPEG at EOI, manifest is one object) so v1's unnamed byte stream
cannot have bytes moved between entries. Pack scripts add v2
with NX_SIGN_V2=1 (`tools/nx-sign-v2.sh`); 5.0.21 and older
hosts refuse such packages. Manifest may declare `"accent": "#RRGGBB"`. Artwork
is PNG-validated (icon <=512KiB/1024px, banner <=2MiB/2048px)
and signed, so the header image shown is author-approved.
Modules page cards: round module image header, name/version/
author/description, frosted blurred-artwork pill, whole card
click opens, only trash Delete pill, no Open pill/toggle. Verified on install and every
load; tamper or wrong contract version is refused. Author
fingerprint pinned per module id — updates must match the key.
Official fingerprint pinned in ModuleLoader; other authors get a
community warning screen (author, permissions, key fingerprint).

## Layout
- Host: player/browser/SMB, BottomNav + Modules toggle, Modules
  screen (+ add, installed list, delete), ModuleLoader,
  ModuleScreenActivity proxy, HostBridge, Settings toggle guard
  (off only when zero modules installed).
- Contract `modules.host`: ModuleHost v1, NexModule entry,
  NxPackage verifier, ModuleRegistry slot hooks.
- Vault module source: `modules-src/vault/` — NOT in the APK.
  Pack with `tools/pack-vault-nx.sh` -> `../vault-<version>.nx`.
  Signing private key: `../module-keys/` (outside source).

## Loading / deleting
Install: + picker -> verify -> warning -> private
`files/modules/<id>.nx` read-only -> DexClassLoader (parent =
app loader, contract types shared) -> live. Replacing a loaded
module needs app restart to load new code.
Delete: module `removalPrompt` + `onRemove` hook first (Vault
restores all files to original places); failure keeps module +
files; success deletes the .nx. Vault data (`files/vault`,
Keystore alias) stays in host private storage, so reinstalling
vault.nx sees existing vault files.

Host/module split: APK is bridge/host only (loader, slots,
card, delete). Module icon/banner/internal UI colours live
inside the .nx only; official Vault palette matches coral
Dimm, community makers choose their own inside their .nx.

5.0.12: host palette contract (ModuleHost.Palette, resolved
fresh every open; Vault uses it so White/Dark/Dimm match inside,
community may ignore), Modules-enable repo popup (Visit repo
disabled until the official repo exists, no fake URL), .nx
open-with installer (NxInstallActivity; toggle off = message +
Back to Home, nothing installed), bottom nav hides sleekly
inside a module page and slides back on return.

5.0.14-test: additive contract v1 (NO bump, Vault compatible) —
per-module HostBridge (loader binds bridge to module id),
ModuleHost.start/update/stop/running module foreground service
(host ModuleForegroundService proxy: dataSync notification with
Stop, wake/Wi-Fi locks, auto-off timer, Wi-Fi change/loss poll
stop; manifest service only, no new permissions — mDNS via
system NsdManager needs no multicast lock), pickFolder (host
picker restricted to local/internal storage, plain local path
result), networkState (Wi-Fi IP/prefix/SSID/gateway/LAN).
Loader delete force-stops the module's service slot first.
Backup/transfer exclude files/smbserver/.

SMB Server module (smb-server-1.0.0.nx, source
modules-src/smbserver/, pack tools/pack-smbserver-nx.sh,
official key): own pure-Java SMB2.1 server (2.0.2 fallback,
multi-protocol negotiate) in the module dex — no viable SMB
server library exists for Android. SPNEGO/NTLMSSP NTLMv2 only
(LM/v1 refused, guest refused when auth required), HMAC-SHA256
signing required for authenticated sessions, negotiate/session/
tree/create/read/write/flush/query-directory/query-info/set-info
(rename/delete-pending/truncate)/close/echo/logoff/lock,
IOCTL = NOT_SUPPORTED, compound + credits. Binds only the
Wi-Fi LAN address, same-subnet private peers only, port 1445
(445 is privileged): Windows Explorer cannot type a port (use
New-SmbMapping -TcpPort on newer Windows), macOS/Linux URLs
carry :1445. mDNS _smb._tcp advertising; NetBIOS UDP 137 best
effort (privileged, usually unbindable — reported in UI).
IPC$/srvsvc share enumeration is phase-2 (pipe opens, IOCTL
NOT_SUPPORTED); direct share + mDNS is the supported path.
Read-only default on; credentials sealed with the module's own
Keystore key (password for eye reveal + NT hash for server);
delete stops the server and wipes creds/settings, shared
folder untouched.

5.0.15-test: Themes module + host theme engine (additive v1).
.nx may carry signed assets/<name> entries (each <=4MiB, total
<=8MiB, signature covers them in sorted bare-name order after
icon/banner; legacy packages unchanged). Contract adds
moduleAsset(name), applyModuleTheme(ThemeSpec),
clearModuleTheme(), activeModuleThemeId(). Host ThemeEngine
stores palette+wallpaper in private files/module-theme,
remembers previous host theme, contrast-guards text roles
(text >=4.5:1), decorates themed activities (wallpaper +
scrim, frosted translucent cards/rows, palette text/controls,
frosted bottom-nav pill, player accent tint only). Picking a
built-in theme in Settings or deleting the Themes module
restores the previous theme. Backup excludes module-theme/.
Akatsuki theme (akatsuki-theme-1.0.0.nx, source
modules-src/themes/, pack tools/pack-themes-nx.sh): red-moon
wallpaper, cloud icon/banner, shuriken accent; artwork is
personal-use fan art inside the .nx only.

5.0.16-test: generic theme revision (additive v1, no contract
bump; old ThemeSpec constructor and installed modules/themes
unchanged). Maker defines mode blur|solid, blur intensity
0-100, palette colours, wallpaper, icon slots (refresh,
navModules, optional navHome/Videos/Network/Settings) and a
launcher-alias choice via ThemeSpec.Builder (docs/
MODULE_THEMES.md). Host: wallpaper replaces solid page; blur
mode = RenderEffect-blurred wallpaper layer (API 31+) or
precomputed box-blurred bitmap fallback, glassy frosted
folder/file cards/rows/nav with contrast-guarded alpha; solid
mode = sharp wallpaper + opaque cards. Themed nav/refresh
icons untinted (inactive nav dimmed), unfilled slots keep host
icons. Launcher: Android icons must be APK resources, so .nx
only choices among host-predeclared generic aliases
(.LauncherDefault/.LauncherShuriken/.LauncherCloud, host-drawn
vector+PNG icons); exactly one enabled, DONT_KILL_APP,
MainActivity never disabled. Remove theme / pick built-in /
delete Themes module restores previous theme + default
launcher icon; startup reconciles alias after app updates.
Modules, data, Vault/SMB untouched. Akatsuki 1.0.1: blur 65,
shuriken refresh+launcher, cloud Modules tab.

5.0.18-test: neutral NexPlayer Theme builder (additive v1, no
contract bump; signed themes/Vault unchanged). Host adds
pickImage (one user image) + applyUserTheme(spec, assets by
SLOT_* key): user-loaded wallpaper/header/refresh/nav icons
validated host-side (magic bytes, decodable bounds, wallpaper
<=8MiB/8192px, icons <=2MiB/2048px, total <=12MiB) and
contrast-guarded before storing in files/module-theme like any
theme. ThemeSpec gains blurStyle frost|soft|deep, headerIcon
slot (Home logo), refreshInvert, navColor (0=surface, guarded
for label contrast). Module nexplayer-theme-1.0.0.nx (id
neel.nex.playertheme, source modules-src/nexplayertheme/, pack
tools/pack-nexplayertheme-nx.sh) is NEUTRAL: no wallpaper or
icons preloaded, just the builder engine — palette variants +
per-role colours, blur/solid/intensity/style, user image slots
for wallpaper/header/refresh/every nav tab, drawer alias
choice, realtime mock-Home preview, Apply/Remove/Save preset/
Reset. Draft in files/nexplayer-theme/ (backup-excluded).
Drawer icon changes only while a theme from the loaded module
is applied; remove/delete restores previous theme + default
drawer icon. Launcher bitmap limit unchanged: host alias slots
only, user images apply in-app (header/nav/refresh).

5.0.19-test host + NexPlayer Theme 1.0.1: classification —
host (only host engine can): normalize/downscale user theme
images instead of refusing whole theme, detailed specific
apply error contract, drawer slot storage. Module: drawer
load-own-image UI (no preloaded choices), pick/apply
downscale, tidy single-line nav rows, pinned-shortcut offer.
Drawer limit plain: Android app drawer bitmap is APK alias
resource only; loaded image cannot replace it — pinned
home-screen shortcut wearing user icon is best route.

5.0.20-test host + NexPlayer Theme 1.0.2: classification —
host (only host decor can): perceptual blur mapping app-wide
(radius 30dp x intensity^1.5, style scales radius only, blurred
layer fully opaque above 0, light style-independent scrim,
glass alpha floor 0x80) so under-100 intensities keep the
wallpaper subject/colours. Module: icon rows stack Pick/Clear
under full-width labels (no truncation at phone widths),
preview mirrors host mapping. No contract change; installed
modules/themes/data survive the host update.

5.1.0 host (versionCode 77): module contract additions, still
contract v1 (NxPackage refuses any other number, so a bump would
lock out every installed module). Modules using them declare
"minHost": 77; older hosts refuse such a module at install/load
with "needs a newer NexPlayer" (NxPackage.checkHost). The Kit's
nxpack fails a package whose dex uses 5.1 types/calls without it.
- Feature switches: manifest "features" (<=16 {id,name,default}).
  The features array is cut out before the flat field reader runs,
  so a feature's id/name can't replace the module's. Host-owned
  state (prefs "module_features", ModuleFeatures/
  ModuleFeatureStore), undeclared ids always off, wiped on delete.
  Modules page: one pill (Features, or Settings when the module has
  a page) opens accessible switch rows + the module's page.
  ModuleHost.featureEnabled / registerFeatureEvents.
- Player controls (NexModulePlayerControls, permission
  "player-controls" required): one-finger vertical swipes per half
  (VerticalSwipe: >48 dp from edges, more vertical than
  horizontal, off while locked/pinching, TV skipped) and up to 3
  tool-row buttons per module, each gated by a feature
  (PlayerModuleSlots; a throwing module is skipped). A button with
  ToolButton.replaces (TOOL_LOCK/ASPECT/SPEED/SLEEP/ROTATE) takes
  that host button's exact place and, without its own icon, the
  host icon; the host button is hidden while the feature is on.
  First module per host button wins; unknown/taken slots are
  dropped. Other module buttons go after the host's own and need an
  icon. Host calls: playerSetBrightness (player window only, never
  the system setting), playerBrightness, playerShowChip,
  playerShowLevel (brightness/volume fill bar, left/right edge),
  playerSetInputLocked/playerInputLocked. While locked, a tap
  shows the unlock icon and a second tap hides it. Phones: the host
  lock button is hidden unless a module replaces it (player-controls
  module); TV keeps it.
- Subtitle panel rows (NexModuleTrackActions, permission
  "player-controls"): rows under the subtitle tracks of Audio &
  Subtitles, one manifest feature each, label <= 40 chars, id
  [a-z0-9_-]{1,32}; a tap closes the panel, then onTrackAction runs.
  A module that throws is skipped. Phones only.
- Player events (permission "player-events" required, else
  registerPlayerEvents returns false): onStart/onPosition
  (<=1/s)/onStop via PlayerEventHub. URIs are sanitized (SMB play
  URIs carry the login as userinfo; query/fragment can carry
  tokens). A listener that also implements PlayerScreenEvents gets
  onPlayerScreenStart(player activity, uri, title) right after
  onStart (e.g. to re-attach a saved subtitle). playerSeek,
  playerPosition, playerAddSubtitle (regular .srt/.ass/.ssa/.vtt/.sub
  file <= 5 MiB, inside the app's private files folder).
- App start (ModuleHost.AppEvents, no permission): the module
  object gets onAppStart(app context) each time Home or the launcher
  is created, only while Modules are on (modules dedupe themselves);
  main thread, each module in its own try/catch.
- Attention dot: setAttention(context, on) puts a red dot on the
  Modules tab and the module's card; per module id, only counted
  while that module is loaded, cleared on delete.
- Self-update (permission "app-update" required): installAppUpdate(
  activity, file) hands the file to Android's installer only if it
  is inside files/updates/ (canonical path) AND is this app's
  package signed with this app's key (SecUtil.verifyUpdateApk). No
  other APK can be installed through the contract.
- 5.2 item actions (NexModuleItemActions, permission "item-actions"
  required): rows in the file/folder ⋮ menu (local, USB and SMB),
  each with its own signed PNG icon (generic module icon if missing
  or bad) and its own manifest feature; files/folders flags; id
  [a-z0-9_-]{1,32}; after the host's rows, before Details. The
  module gets a local path or a login-free smb:// URI
  (ItemActionSlots). Legacy itemMenuLabel rows (local only, lock
  icon, a File) now show for every module that has one.
- 5.2 file details (permission "media-info" required):
  readMediaDetails(context, uri, callback) for a local absolute path
  (no "..") or a login-free smb:// URI of a host NexPlayer knows
  (saved login or found on the network); the host adds the login.
  libVLC parse off the main thread, 10 s timeout, one read per
  module (a newer call drops the older callback). Result is plain
  data (MediaDetails/Track), no HDR field. playerMediaDetails(player)
  reads the playing media, no new parse.
- 5.2 media info places (NexModuleMediaInfo, permission "media-info"
  required): the first installed module with the permission and the
  place's feature on adds a view under the Details rows (video/audio
  files; login-free smb:// URI) and can take over the player's
  ⋯ → Video information (false or a throw → host dialog). Nothing
  changes without such a module (MediaInfoSlots).
- 5.2 position alarm (permission "player-events"): playerNotifyAt(
  player, posMs, alarm) fires once when playback reaches posMs going
  forward (20 ms ticker, only while an alarm is armed and playing);
  a seek jump never fires it; one alarm per module; cleared at the
  end of the file, on a new file and on destroy (PositionAlarms).
- 5.2 playback calls (permission "player-controls"): playerPause,
  playerPlay (through the player's own play button path),
  playerIsPlaying, playerStepFrame(player, +1/-1): pause, then a
  precise seek of one frame (frame rate of the video track, 1/25 s
  if unknown), parked 250 ms before the end (FrameStep).
- 5.3 LAN media (permission "lan-media", minHost 79):
  lanStartDiscovery(context, listener) joins the host's one libVLC
  UPnP discoverer (SSDP); servers are LanServer(id = UDN, name, uri),
  replayed to a new listener; handle.stop() leaves it, the last stop
  ends it, and removing the module stops its handles.
  lanList(context, uri, callback) lists one UPnP folder with libVLC's
  network parse, off the main thread, 15 s timeout; only upnp:// or
  http:// to a private / link-local IP literal (no host names, no
  login); entries are LanEntry(name, uri, kind folder/video/audio/
  other, 0, 0). No Java HTTP anywhere: the release cleartext block is
  untouched. Without the permission discovery is a no-op and lanList
  answers "Not allowed".
- 5.3 Network rows (NexModuleNetworkSource, permission "lan-media"
  required, feature on): rows after the saved SMB servers, read on
  the UI thread when the Network list loads (SMB rows never wait);
  onNetworkVisible(true/false) follows the screen (resume, pause,
  entering shares); refreshNetworkRows() reloads it if showing;
  long-press a row -> Forget (onForgetRow). Tapping a row or folder
  opens a read-only MODE_MODULE browser level listed by listFolder:
  no selection, copy, move, delete, rename, sign-in, item actions or
  listing filters; file menu = Details only; no thumbnails (they
  would read the file over Java HTTP). Files play by their URI.
- Cast (5.4.13, permissions "cast" + "home-actions", feature
  "cast-home", minHost 96): ALL Cast code is host-side —
  libVLC RendererDiscoverer + MediaPlayer.setRenderer() +
  sout chromecast engine (CastVlcEngine/CastBridge), Displays
  dialog, module page, player overlay and routing
  (CastHostState/CastDialogs/CastScreen/PlayerCastMode).
  The cast .nx is a thin enabler only: one entry class
  (NexModule/NexModuleHomeActions), the permissions/feature
  declaration and the cast icon inside its signed package;
  no discovery, UI, state or playback logic. Host Cast is
  dormant unless that enabler is installed and its feature
  is on (no Home icon beside Refresh, no Displays, no
  routing); feature-off/removal stops any session. The
  ModuleHost cast* contract methods remain for the enabler's
  removal hook and older cast modules. See
  docs/CAST_HARD_PLAN.md §25.
- Folder listings (NexModuleBrowser, permission "listing"
  required): hide or badge entries of folder listings (not share/
  server lists), login-free URIs, can't add entries, badges <= 12
  chars, host badges win (BrowserModuleFilter).
- Settings page (NexModuleSettings): createSettings view under the
  feature switches.
- R8: every module-facing interface has a -keep rule;
  ContractKeepRulesTest fails the suite if one is missing.
