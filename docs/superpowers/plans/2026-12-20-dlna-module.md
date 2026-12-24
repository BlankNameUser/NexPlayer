# DLNA module + host 5.3 network-source hook Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** DLNA servers appear automatically in NexPlayer's Network list and browse/play in the app's own browser, through a new host 5.3 hook and a `neel.nex.dlna` module.

**Architecture:** Host 5.3.0 (versionCode 79) adds LAN media calls that use libVLC's UPnP discoverer and network parse (so the release build's cleartext block is untouched), an optional `NexModuleNetworkSource` interface, and a read-only `MODE_MODULE` in `BrowserActivity`. The module owns discovery timing, remembered servers, Forget and filtering; the host owns all traffic and all UI.

**Tech Stack:** Java (Android, minSdk 24, targetSdk 34), libVLC 3.6.5 (`libvlc-all`), JUnit4 JVM tests, Kit `nxpack` (Python), module pack scripts (bash + d8).

**Spec:** `docs/superpowers/specs/2026-12-20-dlna-module-design.md`

## Global Constraints

- Host `versionCode 79`, `versionName '5.3.0'`; contract stays v1 (no `CONTRACT_VERSION` bump), every addition additive.
- New permission string: `"lan-media"`; without it the hook is ignored and LAN calls return an error / nothing.
- Module id `neel.nex.dlna`, version `1.0.0`, `"minHost": 79`, `"signing": 2`, official key, feature `{"id": "servers", "name": "DLNA servers in Network", "default": true}`.
- No Java HTTP from module or host for DLNA; no change to `network_security_config.xml` or `usesCleartextTraffic`. All DLNA traffic is libVLC native.
- No DLNA traffic unless Network is visible AND the module is installed AND `lan-media` held AND feature `servers` on.
- SMB rows are built exactly as today and never wait on modules or discovery.
- DLNA browsing is read-only: no selection, copy, move, delete, rename, sign-in, `NexModuleItemActions`, `NexModuleBrowser` filters. File ⋮ = Details only.
- Not-found window: **8 s** after Network becomes visible. `lanList` timeout: **15 s**.
- Row subtitle copy: `"DLNA"` / `"DLNA · Not found"`. Error copy: `"Can't reach " + serverName`.
- Test suite rule: only the 2 known failures allowed (`SmbProtocolTest > traversalAndAdsRefused`, `SmbServerGuardTest > packScriptAndArtwork`); run `bash .superpowers/sdd/2026-12-20-media-info-revision/suite.sh` (copy it into this plan's ledger folder).
- adb from Git Bash: `MSYS_NO_PATHCONV=1`; Xiaomi serial `7f8cb608` (`.nx` pushes may lose the last letter: check and `mv`).
- Module code imports only `neel.nex.player.modules.host.*` and Android/Java (guard test, like `MediaInfoGuardTest`).

## Review Focus

1. **Leaving Network mid-search** (back, tab switch, screen off) → discovery stops; no callbacks touch a finished activity. Test in Task 3 (`networkVisibleFalseOnPause` guard) and Task 5 (`stopsOnHidden`).
2. **Server answers after the 8 s window** → its row flips from Not found to found without leaving the screen. Test in Task 5 (`lateFoundClearsNotFound`).
3. **Title without extension** (`Episode 3`) with kind video → listed, tappable, plays, counts for next-episode. Test in Task 2 (`kindOverridesExtension`).
4. **Module throws or returns null** in `networkRows` / `listFolder` → SMB rows still shown; DLNA folder shows the error with Try again, no crash. Test in Task 2 (`throwingSourceSkipped`, `nullRowsSkipped`) and Task 4 (`listingErrorShown` guard).
5. **Same server found twice / renamed** → one row (keyed by id), name updated. Test in Task 5 (`duplicateFoundOneRow`).

---

### Task 0: Spike — libVLC UPnP on the phone (throwaway)

Needs the user's laptop with Windows media streaming on (Wi-Fi `AHKTS_4G` set to Private, "Turn on media streaming", test files in Videos/Music incl. one name without an extension and a 3-episode folder).

**Files:**
- Create (NOT committed): `app/src/debug/java/neel/nex/player/DlnaSpikeActivity.java` + debug manifest entry
- Modify: `docs/superpowers/specs/2026-12-20-dlna-module-design.md` (append "Spike results")

- [ ] **Step 1:** Write `DlnaSpikeActivity` (exported, debug only): creates `new LibVLC(ctx, VlcSmbStateChunk options)`, `new MediaDiscoverer(lib, "upnp")`, listens to its `MediaList` events, logs each item's `getUri()`, `getType()`, every `IMedia.Meta` value; for the first server, parses it with `IMedia.Parse.ParseNetwork` (same pattern as `VlcSmbBrowseChunk.browse`), logs sub-items (uri, type, title, duration, track count/types after a `ParseNetwork` on one item); re-creates a folder media from its uri string alone and lists again.
- [ ] **Step 2:** Build/install debug, run `adb -s 7f8cb608 shell am start -n neel.nex.player/.DlnaSpikeActivity`, capture `adb logcat -s DlnaSpike`.
- [ ] **Step 3:** If no server within 15 s, add `CHANGE_WIFI_MULTICAST_STATE` to the debug manifest + hold a `WifiManager.MulticastLock` during discovery and retry.
- [ ] **Step 4:** Play one item's uri: `am start` PlayerActivity with that uri (as the browser does) and confirm playback.
- [ ] **Step 5:** Append **Spike results** to the spec, answering exactly: (a) multicast lock needed? (b) stable server id = which field (UDN in uri / meta)? (c) folder re-list from uri string works? (d) how to tell video/audio/image for extension-less titles (type, track types, mime meta)? (e) duration/size available? (f) play uri form. Commit only the spec: `git commit -m "Spike results: libVLC UPnP on the phone" -- docs/superpowers/specs/2026-12-20-dlna-module-design.md`. Delete the spike files.

Decisions in Tasks 1–5 marked **(spike)** follow these answers.

---

### Task 1: Host LAN media calls (`lan-media`)

**Files:**
- Modify: `app/src/main/java/neel/nex/player/modules/host/ModuleHost.java` (5.3 types + 3 calls)
- Create: `app/src/main/java/neel/nex/player/LanMedia.java` (discovery + list via libVLC, pure mapping helpers)
- Modify: `app/src/main/java/neel/nex/player/HostBridge.java` (wire calls, permission)
- Modify: `app/src/main/AndroidManifest.xml` only if spike (a) = yes (`CHANGE_WIFI_MULTICAST_STATE`)
- Test: `app/src/test/java/neel/nex/player/LanMediaTest.java`

**Interfaces:**
- Produces (in `ModuleHost`, all `public`, nested):
  - `final class LanServer { public final String id, name, uri; public LanServer(String id, String name, String uri) }`
  - `interface LanDiscoveryListener { void onServerFound(LanServer s); void onServerLost(String id); }` (main thread)
  - `interface LanDiscovery { void stop(); }`
  - `final class LanEntry { public final String name, uri, kind; public final long durationMs, sizeBytes; public LanEntry(String name, String uri, String kind, long durationMs, long sizeBytes) }`; kind ∈ `"folder" | "video" | "audio" | "other"`
  - `interface LanListCallback { void onList(java.util.List<LanEntry> entries, String error); }` (main thread, exactly one non-null)
  - `LanDiscovery lanStartDiscovery(Context c, LanDiscoveryListener l);` → never null; no-op handle without permission
  - `void lanList(Context c, String uri, LanListCallback cb);`
  - `void refreshNetworkRows();` (declared here, implemented in Task 3)
- Produces (in `LanMedia`, package-private, static): `static final String PERMISSION = "lan-media"; static final long LIST_TIMEOUT_MS = 15_000; static String kindOf(int vlcType, String title, String uri, <spike d inputs>)`; `static String serverId(String uri, <spike b inputs>)`; `static boolean listable(String uri)` (accepts only `upnp://` and the spike-(f) http forms with a private/link-local host: 10/8, 172.16/12, 192.168/16, 169.254/16, IPv6 fe80::/10, fc00::/7)
- Error copy: `"Can't reach this server"` (timeout or parse failure), `"Not allowed"` (no permission).

- [ ] **Step 1: Write failing tests** in `LanMediaTest`:
```java
@Test public void directoryIsFolder() { assertEquals("folder", LanMedia.kindOf(IMedia.Type.Directory, "Movies", "upnp://x", /*spike*/...)); }
@Test public void extensionlessVideoByType() { /* spike d: e.g. video track or mime video/* */ assertEquals("video", LanMedia.kindOf(IMedia.Type.File, "Episode 3", "http://192.168.1.5:2869/x", ...)); }
@Test public void imageIsOther() { assertEquals("other", LanMedia.kindOf(IMedia.Type.File, "IMG_0001", ..., /* image mime */ ...)); }
@Test public void extensionFallback() { assertEquals("audio", LanMedia.kindOf(IMedia.Type.File, "song.flac", "http://192.168.1.5/a", /* no type info */ ...)); }
@Test public void serverIdStableAcrossAddress() { assertEquals(LanMedia.serverId(uriAt("192.168.1.5"), ...), LanMedia.serverId(uriAt("192.168.1.9"), ...)); } // spike b; if no UDN exists, assert id = uri and record the limit
@Test public void listableOnlyLan() {
    assertTrue(LanMedia.listable("upnp://http://192.168.1.5:2869/desc.xml"));
    assertFalse(LanMedia.listable("http://8.8.8.8/x"));
    assertFalse(LanMedia.listable("file:///sdcard/x"));
    assertFalse(LanMedia.listable("smb://192.168.1.5/share"));
    assertFalse(LanMedia.listable(null));
}
@Test public void noPermissionDiscoveryIsNoop() { /* HostBridge with permissions [] → lanStartDiscovery returns handle, listener never called, stop() safe */ }
@Test public void noPermissionListErrors() { /* callback gets (null, "Not allowed") */ }
```
- [ ] **Step 2:** Run `./gradlew.bat :app:testDebugUnitTest --tests "neel.nex.player.LanMediaTest"` → FAIL (types missing).
- [ ] **Step 3:** Add the `ModuleHost` types/calls (Javadoc each with "5.3", "Needs \"lan-media\"", thread). Implement `LanMedia`: one discovery LibVLC created with `VlcSmbStateChunk`'s options via `tryCreateLib`; `MediaDiscoverer(lib, "upnp")` started on first listener, stopped when the last handle stops; `MediaList` ItemAdded/ItemDeleted → `LanServer` on the main thread; `lanList` parses `new Media(lib, Uri.parse(uri))` with `IMedia.Parse.ParseNetwork` on a worker thread, maps sub-items with `kindOf`, gives up after `LIST_TIMEOUT_MS`; multicast lock held only while discovery runs if spike (a) = yes. Refuse non-`listable` URIs with `"Can't reach this server"`. HostBridge: gate on `permissions.contains(LanMedia.PERMISSION)`; stop all of a module's handles when it is unloaded/removed (same place player-event registrations are dropped).
- [ ] **Step 4:** Run the test class → PASS; run suite → only the 2 known failures.
- [ ] **Step 5: Commit** `git commit -m "Host 5.3: LAN media calls for modules (libVLC UPnP discovery and folder listing, lan-media permission)"` (stage the files above).

---

### Task 2: Network-source slot, item kind, Network rows

**Files:**
- Create: `app/src/main/java/neel/nex/player/modules/host/NexModuleNetworkSource.java`
- Create: `app/src/main/java/neel/nex/player/NetworkSourceSlots.java`
- Modify: `app/src/main/java/neel/nex/player/MediaItem.java` (kind + source fields)
- Test: `app/src/test/java/neel/nex/player/NetworkSourceSlotsTest.java`, add to an existing MediaItem-related test or new `MediaItemKindTest.java`

**Interfaces:**
- Consumes: `ModuleHost.LanListCallback`, `LanMedia.PERMISSION` (Task 1).
- Produces:
  - `public interface NexModuleNetworkSource extends NexModule { String networkFeature(); void onNetworkVisible(Context c, boolean visible); java.util.List<NetworkRow> networkRows(Context c); void listFolder(Context c, String folderUri, ModuleHost.LanListCallback cb); void onForgetRow(Context c, String rowId); final class NetworkRow { public final String id, title, subtitle, folderUri; public NetworkRow(String id, String title, String subtitle, String folderUri) } }`
  - `MediaItem`: `public String kind; public String sourceModuleId; public String sourceRowId;` (null for all existing items). `isVideo()` / `isAudio()`: when `kind != null`, return `"video".equals(kind)` / `"audio".equals(kind)`; else today's extension check.
  - `NetworkSourceSlots` (package-private, pattern of `MediaInfoSlots`): `static final class Entry { Entry(String moduleId, List<String> permissions, NexModule module) }`; `static List<Entry> active(List<Entry> all, PlayerModuleSlots.FeatureCheck check)`; `static List<MediaItem> rows(List<Entry> active, Context c)` → one directory `MediaItem` per row: `name = title`, `uri = folderUri`, `isDirectory = true`, `isSmb = false`, `kind = "folder"`, `sourceModuleId`, `sourceRowId = row.id`, plus the subtitle kept on a new `public String subLine;` field; `static void visible(List<Entry> active, Context c, boolean v)`; `static NexModuleNetworkSource byId(Context c, String moduleId)` (null unless active); Android-facing overloads taking `Context` that read `ModuleLoader.installed` + `ModuleFeatureStore.enabled`.

- [ ] **Step 1: Write failing tests:**
```java
@Test public void noModuleNoRows()            { assertTrue(NetworkSourceSlots.rows(active(), ctx).isEmpty()); }
@Test public void permissionRequired()        { /* module without "lan-media" → not active */ }
@Test public void featureOffSkipped()         { /* check returns false → not active, onNetworkVisible never called */ }
@Test public void nullFeatureSkipped()        { }
@Test public void twoSourcesBothShown()       { /* rows of A then B, in module order */ }
@Test public void throwingSourceSkipped()     { /* A.networkRows throws → B's rows still returned */ }
@Test public void nullRowsSkipped()           { /* A returns null → no rows from A, no NPE */ }
@Test public void rowItemShape()              { MediaItem m = rows.get(0); assertTrue(m.isDirectory); assertFalse(m.isSmb); assertEquals("folder", m.kind); assertEquals("neel.nex.dlna", m.sourceModuleId); assertEquals("DLNA", m.subLine); }
@Test public void kindOverridesExtension()    { MediaItem m = new MediaItem("Episode 3", "http://192.168.1.5/1", false, false, 0); m.kind = "video"; assertTrue(m.isVideo()); assertTrue(m.isMedia()); }
@Test public void otherKindNotMedia()         { m.kind = "other"; /* name "a.mp4" */ assertFalse(m.isMedia()); }
@Test public void noKindUsesExtension()       { assertTrue(new MediaItem("a.mkv", "/x/a.mkv", false, false, 0).isVideo()); }
```
- [ ] **Step 2:** Run → FAIL.
- [ ] **Step 3:** Implement the interface, `MediaItem` fields, `NetworkSourceSlots` (every call wrapped in `try/catch (Throwable)` → `Log.w("NexModules", ...)`, guarded for JVM like `BrowserModuleFilter.warn`).
- [ ] **Step 4:** Run → PASS; suite → only known failures.
- [ ] **Step 5: Commit** `"Host 5.3: network-source hook (module rows in Network, item kind for extension-less media)"`.

---

### Task 3: Network list shows module rows; visibility; refresh; Forget

**Files:**
- Modify: `app/src/main/java/neel/nex/player/BrowserAutoplayChunk.java` (`load()`: snapshot module rows on the UI thread for the Network root)
- Modify: `app/src/main/java/neel/nex/player/ItemSource.java` (`loadItems`/`loadAll` take the snapshot; append after SMB rows)
- Modify: `app/src/main/java/neel/nex/player/BrowserActivity.java` (`onResume`/`onPause` → `NetworkSourceSlots.visible`, only when `mode == MODE_LOCAL && !showingShares && !pickMode`; register as the refresh target)
- Modify: `app/src/main/java/neel/nex/player/HostBridge.java` (`refreshNetworkRows()` → posts a reload to the registered Network screen, no-op if none / finishing)
- Modify: `app/src/main/java/neel/nex/player/ItemMenu.java` + row long-press in `BrowserMiscChunk.java`: module rows show **Forget** only → `onForgetRow(c, sourceRowId)` then reload
- Modify: row subtitle rendering (`ServerListAdapter` / the adapter that draws Network rows): show `subLine` when set
- Test: `app/src/test/java/neel/nex/player/NetworkRowsGuardTest.java` (source-scan guards, `MediaInfoGuardTest` style) + `ItemSourceNetworkTest.java` if `loadAll`'s root branch can be reached with a fake (otherwise guard only)

**Interfaces:**
- Consumes: `NetworkSourceSlots.rows/visible/byId`, `MediaItem.subLine/sourceModuleId/sourceRowId` (Task 2); `ModuleHost.refreshNetworkRows()` (Task 1).
- Produces: `static void NetworkSourceSlots.setRefreshTarget(Runnable reload)` / `clearRefreshTarget(Runnable reload)` used by HostBridge; Network root list = SMB rows (unchanged code) + module rows.

- [ ] **Step 1: Write failing guards:**
```java
@Test public void smbRowsBuiltBeforeModuleRows()   { /* in ItemSource root branch, savedHosts loop precedes the module-rows append */ }
@Test public void moduleRowsSnapshottedOnUiThread() { /* BrowserAutoplayChunk.load references NetworkSourceSlots.rows before new Thread( */ }
@Test public void networkVisibleTrueOnResume()     { /* BrowserActivity.onResume calls NetworkSourceSlots.visible(..., true) */ }
@Test public void networkVisibleFalseOnPause()     { /* onPause calls visible(..., false) and clearRefreshTarget */ }
@Test public void notInPickMode()                  { /* visible(...) guarded by !pickMode */ }
@Test public void forgetOnlyOnModuleRows()         { /* ItemMenu: sourceModuleId != null → only Forget for directory rows at Network root */ }
@Test public void emptyStateNeedsNoRowsAtAll()     { /* empty-state condition counts module rows */ }
```
- [ ] **Step 2:** Run → FAIL.
- [ ] **Step 3:** Implement as listed. Rows go through the same adapter; icon = the host's existing server icon. Empty state only when SMB rows and module rows are both empty. `refreshNetworkRows` re-runs `load()` on the UI thread.
- [ ] **Step 4:** Run → PASS; suite → only known failures; `./gradlew.bat :app:assembleDebug` OK.
- [ ] **Step 5: Commit** `"Host 5.3: module rows in the Network list (visibility, refresh, Forget)"`.

---

### Task 4: Read-only module-source browser mode

**Files:**
- Modify: `app/src/main/java/neel/nex/player/BrowserStateChunk.java` (`public static final int MODE_MODULE = 4;` + `EXTRA_SOURCE_MODULE = "source_module"`; field `String sourceModuleId`)
- Modify: `app/src/main/java/neel/nex/player/BrowserActivity.java` (read extra)
- Modify: `app/src/main/java/neel/nex/player/PlaybackClickChunk.java` (`onItemClick`: module row or module folder → new `BrowserActivity` `MODE_MODULE` with `EXTRA_URI = item.uri`, `EXTRA_TITLE = item.name`, `EXTRA_SOURCE_MODULE`; module file → existing play path with `item.uri` and `item.name`, audio by `isAudio()` as for SMB audio)
- Modify: `app/src/main/java/neel/nex/player/ItemSource.java` (`MODE_MODULE` branch: `NetworkSourceSlots.listBlocking(activity, moduleId, uri, LanMedia.LIST_TIMEOUT_MS + 1000)` → items with `kind`, `sourceModuleId`, size; drop `"other"`; folder sort by name; skip `applyModules`)
- Modify: `app/src/main/java/neel/nex/player/SelectionManager.java`, `BrowserSignInChunk.java`, `ItemMenu.java`: off / Details only in `MODE_MODULE`
- Modify: `app/src/main/java/neel/nex/player/DetailsActivity.java`: module items → name, kind, length/size when known; no slow facts, no `addModulePart`
- Test: `app/src/test/java/neel/nex/player/ModuleModeGuardTest.java`, `NetworkSourceSlotsTest` (add `listBlocking` tests)

**Interfaces:**
- Consumes: Tasks 1–3.
- Produces: `static List<MediaItem> NetworkSourceSlots.listBlocking(Context c, String moduleId, String folderUri, long timeoutMs)` — posts `listFolder` to the main thread, waits on a latch; on timeout / error / inactive module returns empty and sets `static String lastError` (read by the browser like `smb.lastError()`); `MediaItem` from `LanEntry`: `name`, `uri`, `isDirectory = "folder".equals(kind)`, `isSmb = false`, `size = sizeBytes`, `kind`, `sourceModuleId`.

- [ ] **Step 1: Write failing tests:**
```java
@Test public void listBlockingMapsEntries()     { /* fake source returns folder + video + other → 2 items, kinds kept, "other" dropped */ }
@Test public void listBlockingTimeout()         { /* source never calls back → empty, lastError == "Can't reach this server" within timeout */ }
@Test public void listBlockingInactiveModule()  { /* feature off → empty, source not called */ }
@Test public void listingErrorShown()           { /* guard: BrowserAutoplayChunk shows NetworkSourceSlots.lastError with Try again when mode == MODE_MODULE */ }
@Test public void selectionOffInModuleMode()    { /* SelectionManager.isSelectable false when MODE_MODULE */ }
@Test public void menuDetailsOnly()             { /* ItemMenu builds only Details for MODE_MODULE files */ }
@Test public void noBrowserFiltersInModuleMode(){ /* ItemSource skips applyModules for MODE_MODULE */ }
@Test public void noSmbBranchTouched()          { /* MODE_MODULE never calls smb.listFiles / credsFor */ }
@Test public void playUsesItemUriAndName()      { /* PlaybackClickChunk module-file path passes item.uri and item.name */ }
```
- [ ] **Step 2:** Run → FAIL.
- [ ] **Step 3:** Implement. Back behaves like SMB folders (each folder level its own activity, as `PlaybackClickChunk` does for shares). Resume / Watched / Up next badges and next-episode autoplay come from the existing code paths keyed by `item.uri`; verify autoplay picks the next sibling from the current listing in `MODE_MODULE` and fix the branch if it filters to local/SMB.
- [ ] **Step 4:** Run → PASS; suite → only known failures; assembleDebug OK.
- [ ] **Step 5: Commit** `"Host 5.3: read-only browser mode for module network sources"`.

---

### Task 5: Module `neel.nex.dlna` 1.0.0

**Files:**
- Create: `modules-src/dlna/java/neel/nex/player/modules/dlna/DlnaModule.java` (entry; implements `NexModuleNetworkSource`)
- Create: `modules-src/dlna/java/neel/nex/player/modules/dlna/ServerMemory.java` (pure: remembered servers, found set, Not found, rows)
- Create: `modules-src/dlna/java/neel/nex/player/modules/dlna/DlnaScreen.java` (module screen, `MiScreen` look)
- Create: `modules-src/dlna/make_art.py`, `tools/pack-dlna-nx.sh` (copy `tools/pack-mediainfo-nx.sh`; manifest per Global Constraints; description: "DLNA media servers on your Wi-Fi, right in Network: Jellyfin, Plex, a NAS, a TV or a PC. Browse and play them like any folder.")
- Test: `app/src/test/java/neel/nex/player/modules/dlna/ServerMemoryTest.java`, `DlnaModuleTest.java`, `DlnaGuardTest.java`

**Interfaces:**
- Consumes: `NexModuleNetworkSource`, `ModuleHost.lanStartDiscovery/lanList/refreshNetworkRows`, `LanServer`, `LanEntry`, `LanListCallback`.
- Produces: `ServerMemory` (`static final long NOT_FOUND_MS = 8_000`): `void found(String id, String name, String uri, long now)`, `void lost(String id)`, `void forget(String id)`, `void searchStarted(long now)`, `List<NexModuleNetworkSource.NetworkRow> rows(long now)` (sorted by name, case-insensitive; subtitle `"DLNA"` if found this search, else `"DLNA · Not found"` once `now - searchStart >= NOT_FOUND_MS`, else `"DLNA"`), `String save()` / `static ServerMemory load(String)` (JSON: id, name, uri, lastSeen). Stored in the module's SharedPreferences `"dlna_servers"`.

- [ ] **Step 1: Write failing tests:**
```java
// ServerMemoryTest
@Test public void rememberedShowAtOnce()      { m = load(saved1); m.searchStarted(0); assertEquals("DLNA", m.rows(0).get(0).subtitle); }
@Test public void notFoundAfter8s()           { m.searchStarted(0); assertEquals("DLNA · Not found", m.rows(8_000).get(0).subtitle); assertEquals("DLNA", m.rows(7_999).get(0).subtitle); }
@Test public void lateFoundClearsNotFound()   { m.searchStarted(0); m.found("id1","Laptop","upnp://…",9_000); assertEquals("DLNA", m.rows(9_000).get(0).subtitle); }
@Test public void duplicateFoundOneRow()      { m.found("id1","Laptop",u,1); m.found("id1","Laptop-2",u2,2); assertEquals(1, m.rows(3).size()); assertEquals("Laptop-2", m.rows(3).get(0).title); assertEquals(u2, m.rows(3).get(0).folderUri); }
@Test public void sortedByName()              { /* "b", "A", "c" → A, b, c */ }
@Test public void forgetRemoves()             { m.forget("id1"); assertTrue(m.rows(0).isEmpty()); }
@Test public void forgottenComesBackWhenFound(){ m.forget("id1"); m.found("id1",…); assertEquals(1, m.rows(0).size()); }
@Test public void saveLoadRoundTrip()         { assertEquals(m.rows(0).get(0).id, ServerMemory.load(m.save()).rows(0).get(0).id); }
@Test public void corruptSavedIsEmpty()       { assertTrue(ServerMemory.load("{not json").rows(0).isEmpty()); }
// DlnaModuleTest (fake ModuleHost)
@Test public void startsOnVisible()           { mod.onNetworkVisible(c, true); assertEquals(1, host.discoveriesStarted); }
@Test public void stopsOnHidden()             { mod.onNetworkVisible(c, false); assertTrue(host.lastDiscovery.stopped); }
@Test public void stopsWhenFeatureOff()       { host.fireFeature("servers", false); assertTrue(host.lastDiscovery.stopped); }
@Test public void foundRefreshesRows()        { host.listener.onServerFound(new LanServer("id1","Laptop",u)); assertEquals(1, host.refreshCalls); }
@Test public void notFoundTimerRefreshes()    { /* after visible, a refresh is scheduled at NOT_FOUND_MS (fake scheduler) */ }
@Test public void listFiltersOther()          { /* host.lanList returns folder, video, audio, other → callback gets 3 */ }
@Test public void listErrorNamesServer()      { /* lanList error for server "Laptop" root → "Can't reach Laptop" */ }
// DlnaGuardTest
@Test public void contractOnlyImports()       { }
@Test public void noJavaHttp()                { /* no HttpURLConnection, URL.openConnection, Socket, DatagramSocket, okhttp in module source */ }
@Test public void packScriptManifest()        { /* id neel.nex.dlna, version 1.0.0, minHost 79, signing 2, permissions ["lan-media"], feature servers */ }
```
- [ ] **Step 2:** Run → FAIL.
- [ ] **Step 3:** Implement `ServerMemory`, `DlnaModule` (main-thread `Handler` for the 8 s refresh, injectable clock/scheduler for tests; `listFolder` maps root errors to `"Can't reach " + name`), `DlnaScreen` (what it does; "Find it in Network"; switch status; remembered servers with Forget), art, pack script.
- [ ] **Step 4:** Run → PASS; suite → only known failures; pack: `JAVAC="/c/Program Files/Java/jdk-17/bin/javac" TMPDIR=<scratchpad> bash tools/pack-dlna-nx.sh` → `OK neel.nex.dlna 1.0.0 (signed .nx, contract v1)`, output `../nx-test-kit/11-dlna/dlna-1.0.0.nx`.
- [ ] **Step 5: Commit** `"DLNA module: servers in Network, remembered servers, Forget, module screen, pack script (minHost 79)"`.

---

### Task 6: Version, keep rules, docs, Kit

**Files:**
- Modify: `app/build.gradle` (`versionCode 79`, `versionName ... '5.3.0'`)
- Modify: `app/proguard-rules.pro` (`-keep public interface neel.nex.player.modules.host.NexModuleNetworkSource { *; }`, `-keep public class neel.nex.player.modules.host.NexModuleNetworkSource$* { *; }`, `-keep public class neel.nex.player.modules.host.ModuleHost$Lan* { *; }`)
- Modify: `app/src/test/java/neel/nex/player/modules/host/ContractKeepRulesTest.java` (new names)
- Modify: `CHANGELOG.md` (`## 5.3.0 — unreleased (versionCode 79)`: "DLNA servers can appear in Network through a module (permission `lan-media`); browsed read-only in the app's own browser."), `MODULE_BOUNDARY.md` (5.3 section), `docs/VAPT.md` (SSDP UDP 1900 multicast + HTTP to LAN servers, native libVLC, only while Network is open and the switch is on; module stores server names/ids/URIs only)
- Kit (`../NexplayerModuleDevelopmentKit`): `nxpack` `HOST_53 = 79`, `CONTRACT_53_TYPES = {"neel.nex.player.modules.host.NexModuleNetworkSource"}`, `HOST_53_METHODS = {"lanStartDiscovery", "lanList", "refreshNetworkRows"}`, `CONTRACT_53_NESTED` = the `ModuleHost$Lan*` types + `NexModuleNetworkSource$NetworkRow`; `nexmodule-api` copies; `tests/test_nxpack.py` RED-then-GREEN case; `docs/GUIDE.md` section.

- [ ] **Step 1:** Add `ContractKeepRulesTest` expectations + Kit test → run both → FAIL.
- [ ] **Step 2:** Make the changes above.
- [ ] **Step 3:** App suite → only known failures; Kit `python -I tests/test_nxpack.py` → all pass; re-validate `dlna-1.0.0.nx` with the new nxpack (minHost 79 required).
- [ ] **Step 4:** `./gradlew.bat :app:assembleRelease` → check `mapping.txt` keeps `NexModuleNetworkSource` and `ModuleHost$LanEntry` unrenamed.
- [ ] **Step 5: Commit** NexPlayer `"NexPlayer 5.3.0 (versionCode 79): keep rules, docs, changelog for the network-source hook"`; Kit `"Contract 5.3: network sources and LAN media (minHost 79)"`.

---

### Task 7: Phone test (user) — then release

- [ ] Install 5.3.0 debug on Xiaomi `7f8cb608`; push `dlna-1.0.0.nx` to `/sdcard/Download/NexModules53/`; record logcat.
- [ ] Checklist for the user: (1) laptop server appears in Network by itself; (2) close/reopen Network → shows at once; laptop media streaming off → "Not found" after ~8 s, back on → returns; (3) browse folders, sort, back; (4) play a video and an audio file; extension-less title plays; (5) Resume/Watched badges, next episode in the 3-episode folder; (6) ⋮ on a file = Details only; long-press server → Forget; (7) module switch off / module removed → no DLNA row, no discovery in logcat; (8) leave Network → discovery stops (logcat); (9) SMB list unchanged and as fast.
- [ ] After a pass: final review, then release 5.3.0 + DLNA 1.0.0 with the 5.2.0 steps (release APK, changelog date + checksum, main ff + tag on origin, tag + public release on OverhaulxNeel/NexPlayer, NexPlayerModules README + `v5.3.0` release with all .nx, archive `../nx-test-kit/release-5.3.0-<date>/`).
