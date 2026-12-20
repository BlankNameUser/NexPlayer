# DLNA module + host 5.3 network-source hook — design

Date: 20 Dec 2026. Branch: `feature` (host 5.2.0 / versionCode 78, released).
Owner: Chitrarth. Approach chosen in conversation 20 Dec ("go with the
app's own browser showing DLNA"; servers "automatically").

## Why

NexPlayer plays from local storage and SMB only. Many homes have a DLNA
(UPnP AV) media server instead: Jellyfin, Plex, Emby, a NAS, Windows media
sharing, some TVs and routers. The plan (MODULES_PLAN.md, Wave A) lists a
DLNA browser as the next module.

The user's standing rule (see feedback "module buttons replace host
buttons"): modules extend the app's existing screens instead of adding
their own. So DLNA servers live **in the Network section, next to SMB
servers, browsed by the app's own folder browser**, not in a module
screen.

## What the user sees

```
Network
┌────────────────────────────────────────┐
│ 🖥  DESKTOP-PC (192.168.1.5)       ⋮  │   ← saved SMB servers, unchanged
│ 📺  Jellyfin · DLNA                ⋮  │   ← found by the module
│ 📺  Living-room TV · DLNA  Not found ⋮│   ← seen before, not answering now
└────────────────────────────────────────┘
```

- **Automatic.** Opening Network (bottom tab, or Home's Local Network)
  starts a search. Servers appear as they answer (a few seconds). No "add
  server" step.
- **Remembered.** Servers seen before show at once. One that hasn't
  answered after the search window (8 s) shows **Not found**; it can
  still be tapped (the address may still work).
- **Browsing** a server opens its folders in the normal browser: list /
  grid, sort, back, Resume / Watched / Up next badges, next-episode
  autoplay, same as an SMB folder.
- **Playing** opens the normal player (subtitles, A-B Repeat, Media
  Info's Video information all work, since they hook the player).
- **Read-only.** No select mode, copy, move, delete or rename. File ⋮:
  Details only. Server row ⋮ (and long-press): **Forget** (drops it from
  memory until it is found again).
- Video and audio items are listed; images and other items are hidden.
  Folders are always listed.
- **Module or its switch off:** no DLNA rows, no search traffic. Network
  is exactly as in 5.2.

## Goals

1. Host 5.3.0 (versionCode 79): a generic, additive **network-source
   hook** so a module can add rows to the Network list and supply the
   contents of folders under them, shown by the host browser.
2. Host 5.3.0: **LAN media calls through libVLC** (discover UPnP servers,
   list a UPnP folder) gated by a new permission `lan-media`.
3. Module `neel.nex.dlna` 1.0.0, `minHost` 79, official key, signature
   v2: automatic discovery, remembered servers, Forget, filtering.

## Non-goals (first version)

- **Thumbnails / cover art.** DLNA art is served over plain HTTP, which
  the release build blocks for Java code (see Constraints). Files get the
  normal icons.
- **Media Info's part in Details** for DLNA files. The host's
  readMediaDetails covers local + SMB only; extending it is later work.
  (Video information in the player works.)
- **Resume surviving a server address change.** History is keyed by the
  play URL (`SmbClient.stripCredentials(playUri)`); if DHCP gives the
  server a new IP, older resume points don't match.
- Photos, playlists, search, DLNA "renderer" (casting to a TV),
  servers that need a login, servers outside the local network.
- No contract version bump (everything additive within contract v1).

## Anti-goals (a failure even if it "works")

- Loosening the release build's cleartext rule, or talking HTTP over raw
  sockets from module code to get around it.
- Any DLNA traffic when the module is off, removed, or its switch is off;
  or a search that keeps running after Network is left.
- A DLNA folder that looks or behaves differently from an SMB folder
  where it doesn't have to (that is option B, rejected).
- Breaking or slowing the SMB list: SMB rows must show as fast as today,
  never waiting on discovery.

## Constraints (found in the code)

- **Cleartext HTTP is blocked in release** (`res/xml/network_security_config.xml`:
  `cleartextTrafficPermitted="false"`; manifest `usesCleartextTraffic="false"`).
  Java HTTP calls to `http://192.168.x.x` fail in the release APK. libVLC's
  native sockets are not affected (as already noted in that file for SMB).
- **libVLC 3.6.5 (`libvlc-all`) includes UPnP**: `libvlc.so` contains the
  "UPnP devices" service discoverer and ContentDirectory:1 browsing;
  `org.videolan.libvlc.MediaDiscoverer` (ctor `(ILibVLC, String name)`,
  `start()`, `getMediaList()`) is present and kept by R8 in the release
  build (mapping-v5.2.0.txt).
- **SMB browsing already uses libVLC** (`VlcSmbBrowseChunk.browse`: parse
  with `ParseNetwork | DoInteract`, sub-items → `MediaItem`, folder =
  `IMedia.Type.Directory`, name = `Meta.Title`). The UPnP folder listing
  follows the same pattern.
- **The Network list** is `ItemSource.loadAll`, branch
  `mode == MODE_LOCAL && !showingShares`: one `MediaItem` per saved SMB
  host. Tapping a row (`PlaybackClickChunk.onItemClick`) goes into the
  SMB share flow. 111 places branch on `isSmb`; DLNA must not pretend to
  be SMB.
- **Video/audio is decided by file extension** (`MediaItem.isVideo()` /
  `isAudio()`). DLNA titles often have none ("Episode 3"), so DLNA items
  must carry their kind.
- **The app has no `CHANGE_WIFI_MULTICAST_STATE`.** SSDP search replies
  are unicast, so discovery may work without a multicast lock; this must
  be proven on the phone (spike, below). If it doesn't, 5.3 adds that
  normal (auto-granted) permission and the host holds a `MulticastLock`
  only while a discovery is running.
- Modules run with the app's permissions; host calls are main-thread
  callbacks unless stated; a throwing module never breaks the host
  (existing slot pattern: `MediaInfoSlots`, `BrowserModuleFilter`).
- Contract stays v1 (`NxPackage` exact match); new calls need
  `"minHost": 79` and the Kit's nxpack 5.3 tier.

## Approaches considered

- **A. Module supplies rows and folder contents; the host browser shows
  them; LAN traffic goes through libVLC host calls. — CHOSEN.** DLNA
  looks and behaves like SMB (badges, autoplay, sort, player). Most host
  work (a new read-only browser mode), and the module stays the on/off
  owner. libVLC keeps the cleartext rule intact.
- **B. Network rows open the module's own browsing screen.** Less host
  work (row hook + LAN calls) but folders look different, no resume
  badges or next-episode unless the module rebuilds them; against the
  "extend existing screens" rule. Rejected.
- **C. DLNA built into the host, no module.** Simplest, but grows the APK
  and can't be switched off or removed; opposite of the modules
  direction. Rejected.
- (Transport) **Module speaks HTTP/SOAP itself** — fails in release
  (cleartext block) or needs raw sockets that undo a VAPT fix. Rejected.

## Design

### Host 5.3 contract (additive, `minHost` 79)

Permission **`lan-media`**: without it the host ignores the hook and the
LAN calls return an error / nothing.

**LAN media calls on `ModuleHost`** (names are proposals; the builder may
adjust names, not behaviour):

```java
/** 5.3: one discovered UPnP media server. */
final class LanServer { String id; String name; String uri; }
interface LanDiscoveryListener {
    void onServerFound(LanServer s);   // main thread; may repeat for the same id
    void onServerLost(String id);      // main thread
}
interface LanDiscovery { void stop(); }
/** Starts a UPnP search (libVLC "upnp" MediaDiscoverer). Needs
 *  "lan-media". Runs until stop() or the module is unloaded. */
LanDiscovery lanStartDiscovery(Context c, LanDiscoveryListener l);

/** 5.3: one entry of a UPnP folder. kind = "folder" | "video" | "audio" | "other". */
final class LanEntry { String name; String uri; String kind; long durationMs; long sizeBytes; }
interface LanListCallback { void onList(List<LanEntry> entries, String error); } // main thread, one non-null
/** Lists a UPnP folder (or a server's root) through libVLC
 *  (ParseNetwork), off the main thread, 15 s timeout. */
void lanList(Context c, String uri, LanListCallback cb);
```

- `id` is stable per server across searches (the UPnP device UDN if
  libVLC gives it, else the server's MRL without volatile parts). The
  spike decides which.
- `kind`: folder from `IMedia.Type.Directory`; video/audio from the
  sub-item's type / track info / mime if available, else by extension;
  "other" when unknown. Exactly how libVLC exposes this for UPnP items is
  a spike question.
- `uri` is whatever libVLC needs to list (folders) or play (items),
  typically `upnp://…` for folders and `http://…` for media. Never
  contains a login (UPnP has none).

**Network-source hook: optional interface `NexModuleNetworkSource`**

```java
public interface NexModuleNetworkSource extends NexModule {
    String networkFeature();                        // manifest feature id; null = none
    /** Network list opened (true) or left (false). Start/stop searching here. */
    void onNetworkVisible(Context c, boolean visible);
    /** Rows to show under the SMB servers. Main thread, must be quick (no I/O). */
    List<NetworkRow> networkRows(Context c);
    /** List a folder under one of this module's rows (row's folderUri or an entry's uri). */
    void listFolder(Context c, String folderUri, LanListCallback cb);
    /** ⋮ / long-press → Forget on a row. */
    void onForgetRow(Context c, String rowId);
}
final class NetworkRow { String id; String title; String subtitle; String folderUri; }
```

- Host: `ModuleHost.refreshNetworkRows()` lets the module ask the host to
  re-read `networkRows` (new server found, server went Not found). The
  host re-renders the Network list only if it is showing; cheap no-op
  otherwise.
- Host slot class (like `MediaInfoSlots`): every installed module that
  implements it, holds `lan-media` and has its feature on contributes
  rows (not only the first: two sources may coexist). A throw skips that
  module and logs `NexModules` warn.
- Network list = saved SMB rows first (built exactly as today, never
  waiting), then module rows in module order.

### Host browser: read-only "module source" mode

- New browser mode (e.g. `MODE_MODULE`) carrying the module id and the
  folder URI. Tapping a module row opens `BrowserActivity` in this mode at
  `folderUri`; tapping a folder entry opens the next level the same way
  SMB folders do (new activity or in place — follow SMB's behaviour so
  Back works the same).
- Listing: `ItemSource` asks the slot → `module.listFolder` →
  `MediaItem`s. `MediaItem` gains a source marker (module id) and a
  **kind** field used by `isVideo()` / `isAudio()` when set, so titles
  without extensions still count as media. `isSmb` stays false.
- Errors: listing error text from the callback with **Try again**, like
  SMB listing errors. "Can't reach <server>" when the server doesn't
  answer.
- Read-only: selection mode, copy/move/delete/rename, sign-in button and
  module item actions (`NexModuleItemActions`, `NexModuleBrowser`
  listing filters) are off in this mode. File ⋮ shows Details only;
  Details shows the name, kind, and length/size when known (no slow
  facts, no Media Info part).
- Same as SMB: list/grid, sort (name orders; date/size orders fall back
  to name like network folders today), Resume / Watched / Up next badges,
  next-episode autoplay within the listed folder, player launch with the
  entry's play URI and name as title.

### Module `neel.nex.dlna` 1.0.0

- Manifest: `permissions: ["lan-media"]`, `features: [{"id": "servers",
  "name": "DLNA servers in Network", "default": true}]`, `minHost` 79,
  `signing` 2, official key; pack script `tools/pack-dlna-nx.sh` like the
  other modules; source `modules-src/dlna/`.
- `onNetworkVisible(true)`: start `lanStartDiscovery` (if not running);
  after 8 s mark remembered-but-unseen servers **Not found** and call
  `refreshNetworkRows()`. `onNetworkVisible(false)`: stop discovery.
  Also stop when the feature is switched off.
- Memory: module's own SharedPreferences (as Skip Intro does): per server
  id → name, last folder URI, last seen time. No other data stored.
  Wiped when the module is removed (host behaviour). Forget removes one.
- Rows: stable order by name, so rows don't jump as servers answer;
  subtitle "DLNA" or "DLNA · Not found".
- `listFolder`: `lanList`, then drop "other" kinds (images etc.), keep
  folders, video, audio. Names as the server gives them.
- Module screen (Modules tab card): what it does, where to find it
  (Network), the switch status, the remembered servers with Forget.
  Same look as the other modules (MiScreen / UpdatesUi style).

### Spike first (throwaway, before the plan's real tasks)

A debug-only probe on the phone with a real DLNA server must answer:
1. Does `MediaDiscoverer(libVLC, "upnp")` find servers without a
   multicast lock / `CHANGE_WIFI_MULTICAST_STATE`?
2. What MRL / meta does a discovered server have; is there a stable id
   (UDN)? Can a server or folder be re-listed later from its MRL string
   alone (new `Media(libVLC, Uri)` + parse)?
3. For items: is `IMedia.Type` / track info / mime enough to tell video
   from audio from image when the title has no extension? What play URI
   comes back, and does the player play it?
4. Do duration / size come through?
The answers fill in the open points above; if (1) fails, add the
permission + lock; if (2) fails, the host keeps the discovered
`IMedia` objects for re-listing.

### Docs, VAPT, Kit

- MODULE_BOUNDARY.md: the 5.3 hook and LAN calls, permission
  `lan-media`, read-only browser mode.
- docs/VAPT.md: new surface: SSDP (UDP 1900 multicast) and HTTP to LAN
  servers, native (libVLC), only while Network is open and the module's
  switch is on; no data leaves the LAN; module stores server names/ids.
- CHANGELOG 5.3.0; Kit: contract 5.3 tier in nxpack, the new types in
  nexmodule-api; NexPlayerModules README + release when published.

### Testing

- JVM: slot picking (permission, feature off, throwing module, several
  sources), row merging (SMB first, unchanged), kind-based
  isVideo/isAudio, read-only mode rules; module: memory, Not found
  timing, Forget, filtering, rows order. Same suite rule as before (only
  the 2 known failures allowed).
- Keep rules: the new interfaces/classes kept in release
  (`ContractKeepRulesTest`).
- Phone test (Xiaomi 7f8cb608 and/or S20 FE) with a real DLNA server:
  servers appear automatically; remembered + Not found; browse, sort,
  badges, resume, next episode; play video and audio; files without
  extensions; Forget; switch off / module removed → no rows and no
  discovery (logcat); leaving Network stops discovery; SMB list unchanged
  and as fast.

## Calls made while writing this (check these)

- Network's empty state ("no servers") shows only when there are no SMB
  rows **and** no module rows; while a search runs with nothing found
  yet, the list shows the SMB rows (or the empty state) as today — no
  spinner row.
- Discovery keeps running while Network stays open, so a server that
  answers late still appears; it stops when Network is left.
- Audio entries open the way SMB audio files do today (same host path).
- TV is treated like the phone (D-pad works through the same list).
- Release: host 5.3.0 and DLNA 1.0.0 ship together after the phone test,
  with the same release steps as 5.2.0.

## Left to the builder

- Exact class/method names, and how the browser mode is threaded through
  the existing chunks, as long as SMB behaviour and code paths stay
  unchanged.
- Whether module rows open a new BrowserActivity or reuse the current
  one (match SMB's Back behaviour).
- Icons for DLNA rows (reuse a host network/server icon).
- Task split and order after the spike.

## Spike results (20 Dec, Xiaomi 7f8cb608 + Windows media streaming on CHITRARTH-LAPII)

- **(a) Multicast lock: not needed.** `MediaDiscoverer(lib, "upnp")` found
  the server ~1 s after `start()` with no lock and no
  `CHANGE_WIFI_MULTICAST_STATE`. 5.3 adds no permission.
- **(b) Stable id: yes.** The discovered server media has
  `Meta 6 (Description)` = the UPnP UDN (`uuid:bf1c57c4-…`); the same uuid is
  inside its MRL (`…control=uuid:<udn>+urn:upnp-org:serviceId:ContentDirectory&ObjectID=0`).
  Server MRL form: `upnp://<ip>:<port>/upnphost/udhisapi.dll?control=…&ObjectID=0`
  (Windows); name = `Meta 0 (Title)`, here `"CHITRARTH-LAPII: <account>:"`
  (Windows' own format: shown as given, trailing ':' trimmed).
- **(c) Re-list from the URI string: yes.** `new Media(lib, Uri)` + parse
  `ParseNetwork` listed the same 4 root folders as the live discovered
  media (~0.5–0.7 s per folder; slowest seen 2.2 s).
- **(d) Kind:** libVLC gives only `Type` (2 = directory, 1 = file). Titles
  have no extension (`"Screen Recording 2025-11-10 191714"`), but item
  URIs usually do (`…/1_OC0yOTY.mp4`, `…/1_Qi0xNTI.jpg`); some don't (an
  audio item `…/1_NC0yNjY`). Audio items carry Artist/Album metas (even
  `[Unknown Artist]`). No upnp:class or mime is exposed. Rule: directory →
  folder; else extension of the title, then of the URI path, decides
  (video / audio / image → "other"); no extension: Artist or Album meta
  present → audio, else video (the player plays audio-only streams too).
- **(e) Duration / size:** not in listings (only after parsing the item:
  duration 27 997 ms). LanEntry gets 0 = unknown for both.
- **(f) Play URI:** `http://<ip>:10243/WMPNSSv4/<id>/1_<obj>.mp4`; the
  normal PlayerActivity played it (libVLC native HTTP, so the release
  cleartext block doesn't apply) — video decoding started in ~1 s.
- Windows' tree is deep and library-shaped (Music / Pictures / Playlists /
  Videos → All Videos, Folders, Rating, …): browsing it as folders works;
  empty folders are common ("Folders" listed 0).
