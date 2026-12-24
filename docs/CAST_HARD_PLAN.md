# Cast HARD PLAN — one route, no fallbacks, build later

Status: PLAN ONLY (2026-12-23, Neel: "don't build now, Plan it
only, hard plan, super long fallback free code friendly pick
friendly plan. Will build it later.")
Supersedes docs/CAST_PLAN.md as the build spec. Nothing in
this file is implemented until Neel says build. When he does,
implement THIS file top to bottom, in order, no improvising
a second engine, no fallback chain, no silent substitutions.

================================================================
## 0. Evidence ledger (why this route, why nothing else)
================================================================

Every route tried on Neel's real TV (Haier Matrixx EE S80,
Chromecast built-in, 192.168.10.123) + phone, 2026-12-23:

| # | Route | Device evidence | Verdict |
|---|-------|-----------------|---------|
| 1 | Custom NexPlayer-to-TV protocol (pairing/ECDH/chunk gate) | Buggy/weird UX, couldn't send | ABANDONED by Neel |
| 2 | Raw Cast V2 sender in module (mDNS+TLS8009+protobuf) | Discovery OK, TLS OK, TV closes after first message, 0B back, auth/connect both | DEAD on this TV |
| 3 | Google Cast SDK host bridge + Default Media Receiver, direct serve | Connected, receiver pulled 3.1MB, refused: H.264 1220x2712 portrait over receiver frame limits, INVALID_MEDIA_SESSION_ID/2001 | Connects, cannot play all files |
| 4 | Google SDK + own probe/remux/MediaCodec transcode | Conversion copied oversized frame as-is (bug), then true re-encode hit MediaCodec IllegalStateException (HW codec/driver) | DEAD, own conversion deleted |
| 5 | Partial libVLC renderer (name-matched, chunk-server URL, no --sout-keep) | Stuck Connecting forever, silent Stopped | Integration gaps, not VLC's flow |
| 6 | Exact-VLC copy 5.4.6/cast-2.2.0 (current) | TV discovered, "Connected", loading->buffering->error code 3, sent application/octet-stream, volume bar no update, diagnostics engine=google (stale label) | CLOSEST. Gaps identified below; this plan fixes gaps inside the SAME route |

External evidence: Crunchyroll casts fine to same TV with TV
app not installed => receiver healthy, official senders work.
VLC Android casts (Neel's reference) => libVLC renderer+sout
route works on this class of TV when integrated exactly.

DECISION (single, deterministic, no fallback):
**Host libVLC RendererDiscoverer + MediaPlayer.setRenderer()
+ sout chromecast chain, integrated exactly as VLC Android
does it, feeding ORIGINAL media URIs. Module = UI + source
resolution only. No Google SDK. No raw protocol. No own
transcode/remux/server. No second engine. If this route
fails a step, the fix is inside this route or an honest
error — never a silent switch to another engine.**

Why this is the only all-files route: sout chromecast
decides per-file inside libVLC — passthrough when receiver
supports codec/container/frame, transcode (video+audio)
when it does not. That decision already exists, tested, in
the library NexPlayer ships (libvlc 3.6.5 strings verified:
stream_out/chromecast, deviceauth, CC1AD845,
sout-chromecast-conversion-quality, microdns renderer).

================================================================
## 1. Current code audit (5.4.6 / cast-2.2.0) — exact gaps
================================================================

Host: CastBridge.java (257), CastLoadGate.java (101),
CastVlcEngine.java (337), CastVlcOptions.java (33).
Module: CastModule 544, CastScreen 387, CastUtil 304,
CastDialogs 251, CastCasting 251, CastSmbSource 268,
CastUi 223, CastRemote 195, CastSource 57, CastLog 40.

Gap list (each maps to a plan section):
G1. Separate bare LibVLC instance: CastVlcEngine creates
    `new LibVLC(app, CastVlcOptions.libOptions())` with ONLY
    3 sout options + -v. VLC Android uses the app's ONE
    LibVLC with full VLCOptions.libOptions (network caching,
    http, smb, audio, chromecast prefs). Bare instance =
    different network/codec behaviour than the player that
    already plays these files locally. -> §4
G2. content:// URIs passed raw to libVLC (CastCasting
    castPickedUri -> loadDirect(uri.toString())). libVLC
    cannot open Android content:// picker URIs by itself;
    VLC Android resolves picked media to real path / fd
    before Media creation. Screen recordings picked via
    picker = content:// => EncounteredError code 3 is
    fully consistent with this. -> §6 source table
G3. "Connected" is fake: snapshot connected = selected!=null.
    No receiver session exists until sout connects during
    play. UI says Connected before anything proved. -> §5
G4. Volume: volume field init -1, setVolume writes
    player.setVolume(v*100), snapshot returns local field,
    no MediaPlayer.Event.VolumeChanged / AudioVolume
    handling, no initial read from player.getVolume().
    Bar shows stale/unknown, no sync either direction. -> §9
G5. Error code 3 = generic EncounteredError, zero detail:
    no libVLC log capture (LibVLC.setOnNativeCrashListener
    is not log; use --verbose + logcat tag / IMedia event /
    player state), no media URI scheme in error, no stage.
    "sent application/octet-stream" is leftover module
    contentType (CastUtil:245) — meaningless in VLC route,
    must be deleted from UI/diagnostics. -> §11, §12
G6. Diagnostics engine label stale: CastModule:154 derives
    engine from deviceId prefix "vlc:" which current ids
    (name|type) never have => always engine=google. -> §12
G7. Load threading: Media created on cast-vlc-load thread,
    setMedia/play posted to main; player events posted to
    main; but connect/load/stop all main.post with no
    ordering token — rapid pick/retry can interleave
    newPlayer/releasePlayer with pending load thread.
    No generation counter. -> §7
G8. RendererItem retain/release: onEvent retains every
    event item, never releases deleted/replaced items;
    items map keyed name|type (two TVs same name collide;
    type not shown). VLC retains discoverers+items with
    lifecycle in RendererDelegate. -> §5
G9. Discovery lifecycle: started on first listener, never
    stopped, thread per ensureDiscovery guard bool only;
    if LibVLC creation fails discoveryStarted stays true
    forever (no retry). Multicast lock: VLC Android holds
    WifiManager.MulticastLock for microdns; current code
    holds none => discovery may silently miss on some
    ROMs/power states. -> §5
G10. No position/duration tick: snapshot reads getTime/
    getLength only when broadcast happens (events).
    Seek bar/duration/volume in dialog update only on
    player events => frozen UI between events. -> §9
G11. Subtitle slave: priority 2, raw subtitleUrl string;
    no check slave accepted, no .vtt content path
    resolution for content:// sidecars. -> §10
G12. SMB: userinfo embedded in smb URI (CastCasting:92).
    Must verify libVLC smb access with userinfo in cast
    instance + credentials never logged (log redacts
    userinfo already — keep, add test). -> §6
G13. CastLoadGate still present from Google era: audit
    whether gate semantics (single-flight, control
    gating) match VLC player events; keep only what
    §7 state machine needs, delete rest. -> §7
G14. Module UI: Now Playing dialog + Cast page duplicate
    controls (Play/Stop/volume in both), ghost overlap
    history, slider thumb padding fixed 2.1.5 (14dp) —
    verify retained. One Stop rule. -> §13

================================================================
## 2. Architecture (final shape)
================================================================

```
MODULE (.nx, UI + source resolution ONLY)
  CastModule / CastScreen / CastDialogs / CastUi
  CastCasting (source -> CastRequest)
  CastSmbSource (folder -> first video, saved-login uri)
  CastRemote (controls -> host API, gated by state)
  CastLog (diagnostics ring, redacted)
        |  ModuleHost cast API (contract, permission "cast")
        v
HOST (bridge, libVLC only)
  CastBridge (API facade, permission gate, validation)
  CastVlcEngine (discovery, renderer, player, events)
  CastVlcOptions (exact VLC options, pure, tested)
  CastStateMachine (NEW, pure, tested) §7
  CastUriResolver (NEW, host) content:// -> path/fd §6
        |
        v
  libVLC renderer + sout chromecast -> TV receiver
```

Rules:
- Module never touches libVLC, sockets, codecs, servers.
- Host never renders module UI, never knows file picking.
- One LibVLC instance for cast (see §4 decision), one
  MediaPlayer per selected renderer, one selected renderer.
- Contract API additive only; minHost bump justified in
  §15. Old modules on new host: cast API unchanged shape
  unless §15 says otherwise.

================================================================
## 3. Pick-friendly decision tables
================================================================

### 3.1 Source type -> what host receives
| Source | Module resolves | Host receives | Notes |
|--------|-----------------|---------------|-------|
| Local file (path) | absolute path, title | file:// uri | Direct |
| Picked file content:// | display name, mime | content:// uri + grant | Host CastUriResolver: real path if queryable, else ParcelFileDescriptor dup -> /proc/self/fd/N path for libVLC; grant held until Stop |
| SMB file | smb:// uri + saved-login userinfo | smb uri | Credentials in-memory only, redacted in log |
| SMB folder | first video name-order (existing rule) | its smb uri | No video -> honest toast, no load |
| Stream URL http(s) | url as typed | http uri | No custom headers (honest limit) |
| Player handover | current uri + position | same as its type + startPositionMs | Phone playback pauses on cast start |
| Vault file | NOT castable v1 | — | Honest refusal row, no fake |
| DLNA item | http url from DLNA module item action | http uri | Same as stream URL |

### 3.2 Codec/container/frame matrix (libVLC sout decides)
Module/host do NOT probe, remux, or transcode. Table is
expectation + test matrix, not code branches:
| File | Expected sout behaviour | UI wording |
|------|-------------------------|------------|
| MP4 H.264 <=1080p AAC | passthrough/direct | Playing on TV |
| MP4 H.264 1220x2712 portrait | transcode+downscale in sout | Playing (converting on phone may buffer) |
| MKV H.264/HEVC AC3/DTS | transcode audio and/or video | same |
| 4K HEVC | transcode, slower start, battery | honest buffering state, no fake % |
| AV1 | transcode if decoder present in libvlc, else error stage=decode | honest error |
| Audio-only MP3/FLAC | audio cast (--no-sout-chromecast-video NOT set unless audio-only mode chosen later) | Playing |
| DRM / encrypted | cannot | honest refusal |
| Corrupt/unsupported | EncounteredError stage=load | error taxonomy §11 |

### 3.3 Device discovery/selection
| Situation | Behaviour |
|-----------|-----------|
| Cast page opened | discovery starts (host), list fills async, "Searching..." row until first result or 10s |
| No device 10s | guide row: same Wi-Fi, Chromecast built-in on, TV input; rescan button |
| One device | row, tap = select (NOT "Connected" yet, §5 states) |
| Multiple | list all, name + type, selected check |
| Selected device disappears | state device-lost, controls disabled, pending load cancelled, honest line |
| Pick file before device | pending request held, device dialog, then load (§7) |
| Pick device before file | selected state, then pick file/URL/SMB/player |
| Re-pick same device | no-op if selected+idle; if error state, fresh player (§7) |
| Stop | player stop+release, selected cleared, discovery continues |

================================================================
## 4. LibVLC instance decision (verify before coding, §16)
================================================================

Option A (preferred if safe): reuse host app's existing
LibVLC instance + its full options, adding chromecast
options only if instance options can include them from
app start (VLCOptions.libOptions includes sout chromecast
options always in VLC Android). Check: does NexPlayer main
player LibVLC creation include --sout-keep etc.? If adding
3 options to main instance is behaviour-neutral for local
playback (VLC ships them always), do that: ONE instance,
exactly VLC.
Option B: dedicated cast LibVLC with FULL option set copied
from host player options + chromecast options (not bare 3).
Decision rule: A if local playback regression tests +
device checklist pass; else B. Never bare-3-options again.
Record decision + evidence in CAST_PLAN.md when built.

================================================================
## 5. Discovery + selection (host CastVlcEngine)
================================================================

Copy RendererDelegate faithfully, with lifecycle:
- start(): for each RendererDiscoverer.Description in
  RendererDiscoverer.list(libVlc): create, setEventListener,
  retain in list, start with retry 5x1s on discovery thread.
- MulticastLock: acquire WifiManager.MulticastLock
  ("nexplayer-cast") before discoverers start, release on
  engine shutdown; reference-counted false. Verify VLC
  Android behaviour in clone (RendererDelegate / network
  service) and mirror; if VLC does not, still do it —
  microdns needs multicast on Android, document why.
- Items: map id -> RendererItem, id = name|type|host if
  available from item fields; retain on add, release on
  delete/replace/stop. Never leak retained items.
- Events marshalled to main handler; device list broadcast
  to listeners (copy list before iterating).
- Failure: discovery thread exception => state
  discovery-error with message, discoveryStarted reset so
  next startDiscovery retries. No permanent dead flag.
- Selection: connect(deviceId) only SELECTS renderer and
  creates fresh MediaPlayer with setRenderer before media.
  State name = "selected", UI wording "Selected — pick
  something to cast" / during load "Connecting to TV...".
  "Connected" wording ONLY after first Buffering/Playing
  event from player (receiver session real). This kills
  fake-Connected (G3).
- Device lost while selected/playing: ItemDeleted for
  selected id => stop player, state device-lost, error
  taxonomy E_DEVICE_LOST, module clears pending.

Signatures (host, package neel.nex.player):
  final class CastVlcEngine implements CastBridge.Backend,
      RendererDiscoverer.EventListener
  void ensureDiscovery(Context)        // idempotent, retryable
  void shutdownDiscovery()             // release all, lock off
  boolean selectRenderer(String deviceId)
  List<ModuleHost.CastDevice> deviceList()
  // CastDevice(id, displayName, type) — add type field if
  // contract allows additive; else encode in id only.

================================================================
## 6. URI resolution (host CastUriResolver, NEW)
================================================================

Problem G2 is the prime suspect for code 3 on picked
screen recordings. Deterministic resolution, in order,
first success wins, failure = E_URI_UNREADABLE with scheme:
1. file:// / plain path: verify File.canRead, pass path.
2. content://: query MediaStore DATA column via
   ContentResolver; if path exists+readable, pass path.
3. content:// fallback: openFileDescriptor(uri,"r"),
   dup fd, pass "/proc/self/fd/"+fd to libVLC Media;
   HOLD ParcelFileDescriptor in engine until Stop/error/
   new load (closing early = mid-play death). Seekability:
   fd path is seekable for regular files.
4. smb:// / http(s)://: pass through unchanged.
5. Anything else: E_URI_UNSUPPORTED scheme named.
Module side: when picking, take persistable URI permission
where offered; pass content uri + display name + mime to
host; module does NOT copy file to cache (no duplicate
storage, no stale copy). If fd route fails on device test,
plan B inside same route: copy-to-cache with progress +
delete on Stop — only if §16 verification proves fd route
broken in libvlc 3.6.5. Decide by evidence, one route in
final code, delete the other.

  final class CastUriResolver {
    static final class Resolved {
      final String libVlcUri;      // path or uri string
      final ParcelFileDescriptor heldFd; // nullable
      final String scheme;         // for diagnostics
    }
    static Resolved resolve(Context, String uri)
        throws CastError;
  }

================================================================
## 7. State machine (CastStateMachine, NEW pure + tested)
================================================================

States: idle, discovering, selected, loading, buffering,
playing, paused, ended, stopping, error, device-lost.
Generation counter: every select/load/stop increments
generation; async completions (load thread, player events
from released player) check generation, stale = dropped
+ logged. Kills interleave races (G7).

Transitions (only these; anything else = dropped+logged):
  idle --startDiscovery--> discovering
  discovering --deviceSelected--> selected
  selected --load--> loading
  loading --Buffering--> buffering
  buffering --Playing--> playing
  loading --Playing--> playing
  playing --Paused--> paused ; paused --Playing--> playing
  playing/paused --EndReached--> ended
  ended --load--> loading ; ended --stop--> idle
  any --EncounteredError--> error (stage recorded)
  error --load(retry same/new)--> loading (fresh player)
  error --stop--> idle
  selected/loading/playing --deviceLost--> device-lost
  device-lost --select--> selected ; --stop--> idle
  any --stop--> stopping --> idle (player released)
Controls gating: play only paused; pause only
playing/buffering; seek only playing/paused with
duration>0; volume only selected..playing (see §9);
Stop always when selected or beyond. Exactly one LOAD
per user cast action; load while loading/buffering =
dropped (not queued), logged with caller.
Pending request (file picked before device): module holds
ONE pending CastRequest; select device consumes it once;
plain disconnect/device-lost clears it with honest line;
error does NOT auto-retry (user taps Play = reload same
request, fresh player, generation++).

  final class CastStateMachine {
    enum State {...}
    State state(); int generation();
    boolean transition(Event e); // false = dropped
    boolean canLoad(); boolean canPause(); ...
  }
Unit tests: every transition row, dropped rows, generation
stale-drop, control gating matrix.

Threading rules:
- All engine state mutations on main thread.
- Discovery start/retry + Media construction + URI
  resolution on named background threads, results posted
  to main with generation token.
- Player events: libVLC callback thread -> main.post,
  check player identity + generation before applying.
- Listeners called on main only. Module UI updates main.
- No synchronized blocks around listener calls.

Lifecycle:
- Engine lives in host process; discovery while Cast page
  or session active; stop discovery when module screen
  closed AND no session (mirror RendererDelegate app-life
  if simpler, but release multicast lock when idle).
- Activity rotation / module screen close: session keeps
  playing, state re-read on return via castState().
- Host process death: session ends (honest, no fake
  resume); module shows idle on return.
- Stop: player.stop, release player, close held fd,
  clear selected, state idle, discovery continues if
  Cast page open.

================================================================
## 8. Load sequence (exact, deterministic)
================================================================

1. Module builds CastRequest(uri,title,startPositionMs,
   subtitleUriOrEmpty, sourceKind) -> host castLoad.
2. Host validates permission "cast", selected renderer,
   state canLoad; else E_NOT_SELECTED / E_BUSY dropped.
3. generation++; state=loading; broadcast.
4. Background: CastUriResolver.resolve; Media(libVlc,uri);
   media options = CastVlcOptions.mediaOptions(startPos)
   exactly VLC: :sout-chromecast-audio-passthrough=true,
   :sout-chromecast-conversion-quality=2,
   :start-time=<sec> if >0. Subtitle slave if present (§10).
5. Main: if generation stale, release media+fd, drop.
   player.setMedia(media); media.release(); player.play().
6. Events drive buffering->playing; UI "Connecting..."
   during loading, "Buffering..." buffering, title +
   "Playing on <TV>" playing. Connected wording only now.
7. EncounteredError: state error, stage=load if before
   first Playing else stage=playback, error taxonomy §11,
   held fd closed, player kept for diagnostics snapshot
   then released on next load/stop.
8. Load timeout: 30s in loading/buffering without Playing
   => E_LOAD_TIMEOUT honest error (sout conversion of 4K
   can be slow; 30s then user retry; NO auto fallback).
   Timer cancelled on Playing/error/stop/generation change.

================================================================
## 9. Controls: play/pause/seek/volume/position sync
================================================================

- Play/pause: player.play()/pause() gated §7; UI icon
  from state machine, never optimistic toggle.
- Seek: player.setTime(ms); seek bar drag: show target
  time while dragging, send on release only; seek while
  paused allowed; duration from player.getLength(),
  position player.getTime().
- Position tick: host Handler 500ms while
  buffering/playing/paused broadcast snapshot (pos,dur,
  volume); stop tick in other states. Fixes frozen UI G10.
- Volume (G4 fix): on select/load, read player.getVolume()
  (0..100, -1 unknown => UI shows "Volume" no number,
  slider at last known or 50 disabled until known).
  setVolume(v 0..1): player.setVolume(round(v*100));
  listen MediaPlayer.Event.VolumeChanged (verify exact
  event constant in libvlc 3.6.5 bindings §16) -> update
  snapshot volume, broadcast; module slider follows
  broadcast unless user currently dragging (drag wins,
  send live throttled 100ms, final on release).
  Slider padding 14dp both sides (thumb never clipped),
  seek+volume, page+dialog shared CastUi.seek.
  Note honestly: renderer volume may map to TV volume or
  stream volume depending receiver; UI label "Volume".
- Mute: no separate mute button v1 (volume 0 = mute).
- One Stop button per surface; page and dialog share
  state, dialog is not a second session.

================================================================
## 10. Subtitles + metadata
================================================================

- Same-name .vtt sidecar (local/SMB): module resolves
  sidecar uri, host addSlave(Subtitle, priority 2, uri)
  before setMedia; content:// sidecar goes through
  CastUriResolver too, held fd list.
- Embedded subtitles: libVLC sout handles per its rules;
  no track picker v1, honest line in guide text.
- Non-.vtt sidecars (.srt): not sent v1, guide says so.
  (Future: convert srt->vtt in module, separate plan.)
- Metadata: title from module (file display name / URL
  host / SMB name), shown in Now Playing + dialog.
  No artwork v1. Duration/position from player only.

================================================================
## 11. Error taxonomy (every failure named, no generic)
================================================================

| Code | Stage | User wording | Diagnostics fields |
|------|-------|--------------|--------------------|
| E_DISCOVERY | discovery | Couldn't search for TVs | exception class+msg |
| E_NO_DEVICE | select | That TV is no longer found | deviceId |
| E_DEVICE_LOST | session | TV disconnected | device name |
| E_NOT_SELECTED | load | Pick a TV first | — |
| E_BUSY_DROPPED | load/control | (log only, no toast) | caller, state |
| E_URI_UNREADABLE | resolve | Phone couldn't open that file for casting | scheme, resolver step |
| E_URI_UNSUPPORTED | resolve | That kind of link can't be cast | scheme |
| E_SMB_LOGIN | load | SMB login missing/expired — open folder once | host only, no credentials |
| E_LOAD | load | TV couldn't start that file | uri scheme, source kind, libvlc state |
| E_LOAD_TIMEOUT | load | TV didn't start in 30s — try again | waited ms, state |
| E_PLAYBACK | playback | Playback stopped on TV | position, duration |
| E_PERMISSION | api | Cast permission not granted | moduleId |
Delete: "code 3", "sent application/octet-stream", any
contentType in cast UI/diagnostics (VLC route has none).
EncounteredError mapping: before first Playing = E_LOAD,
after = E_PLAYBACK. libVLC log: enable verbose in debug
diagnostics only; release diagnostics = state log §12.

================================================================
## 12. Diagnostics (module CastLog, keep + fix)
================================================================

- Ring last 20 events, timestamped, on Cast page
  Diagnostics section + dialog detail line.
- Events: discovery start/found/lost, select, load
  caller+sourceKind+scheme (credentials redacted),
  resolver step, state transitions, dropped actions,
  error code+stage, volume known/changed, stop.
- Engine label fixed: literal "vlc-renderer" (delete
  deviceId-prefix derivation G6).
- Copy-diagnostics button (long-press section) for Neel
  to paste; redaction test: smb password never appears.
- Diagnostics never block UI, never log file contents,
  tokens, or full SMB userinfo.

================================================================
## 13. UI states (Modules mechanism, calm, one accent)
================================================================

Cast page sections: header (icon tile in module, title,
one-line description "Chromecast / built-in TV cast"),
status line (state wording §5/§8, error wording §11),
TV section (Searching / device rows check / guide),
NOW PLAYING section only when selected+ (title, state,
seek, Play/Pause + Stop, volume), CAST section
(Pick a file / Paste stream URL + Cast URL), guide text
(limits honest: DRM no, .vtt only, conversion may
buffer), Diagnostics section.
Dialog (item/player entry): same state, title, detail,
seek, Play/Pause primary, volume, one Stop, close X
(closing dialog does NOT stop cast).
States visual: loading/buffering = indeterminate progress
in status line only, no fake %; error = status + detail
in dialog, Play button becomes Retry (reload same);
ended = "Finished on TV", Play = replay, Stop clears.
Ghost overlap: no window animations on module open/dialog,
bottom bar hide instant, screen rebuild single tree
in-place updates (existing rules, regression checklist).
Sliders: 14dp side padding, thumb fully visible 0/100.
White/Dark/Dimm/user theme tokens only, icon inside .nx.

================================================================
## 14. Files: create / modify / delete (code-friendly)
================================================================

HOST (app/src/main/java/neel/nex/player/):
- CREATE CastStateMachine.java (pure, §7)
- CREATE CastUriResolver.java (§6)
- CREATE CastError.java (taxonomy §11, code+stage+msg)
- MODIFY CastVlcEngine.java: §4 instance, §5 discovery/
  lock/retain-release, §7 generation+state machine,
  §8 load+timeout, §9 tick+volume events, §11 errors
- MODIFY CastVlcOptions.java: only if §4/§16 evidence
  changes options; keep pure+tested, exact VLC values
- MODIFY CastBridge.java: validation, error passthrough,
  delete Google-era fields if any remain
- DELETE CastLoadGate.java if state machine subsumes it
  (audit first; if kept, rename purpose in comment)
- MODIFY main LibVLC creation site IF §4 Option A
  (add chromecast instance options, regression test)
- TESTS: CastStateMachineTest, CastUriResolverTest
  (scheme table), CastVlcOptionsTest (exact strings),
  CastBridgeTest (permission/gating), redaction test

MODULE (modules-src/cast/.../modules/cast/):
- MODIFY CastModule.java: engine label fix, pending
  request single-consumption, state wording, retry
- MODIFY CastCasting.java: CastRequest build, content
  uri + name + mime pass-through, SMB redaction keep
- MODIFY CastScreen/CastDialogs/CastUi: §13 states,
  volume slider sync+padding, diagnostics copy
- MODIFY CastRemote.java: gating mirror §7, drag rules §9
- MODIFY CastUtil.java: DELETE contentTypeFor cast use
  (octet-stream), keep uriKind/fileTitle/smb parse
- MODIFY CastLog.java: 20-ring, redaction, copy text
- KEEP CastSmbSource/CastSource (audit folder rule)
- TESTS: CastGuardTest (no google/raw/server tokens,
  description wording, icon inside, minHost),
  CastUtilTest, CastLogTest (redaction), pending tests

KIT/DOCS:
- ModuleDevelopmentKit: cast permission + minHost docs
  sync if contract changes; GUIDE cast section = §3 tables
- docs/CAST_PLAN.md: update decision record when built
- NexPlayerModules README: cast description, no TV-app
  mention rule for modules repo still applies

Versioning when built: host 5.4.7/code90 release
(installs over 5.4.6), cast-2.3.0.nx minHost 90 if API
changed else minHost 89. Justify host bump in delivery:
only host carries libVLC renderer/resolver/state.

================================================================
## 15. Contract API (ModuleHost cast, additive)
================================================================

Keep existing shape unless verification §16 forces change:
  castStartDiscovery(moduleId, listener) -> CastSearch
  castRegisterListener(moduleId, listener)
  castConnect(deviceId)        // = select renderer §5
  castLoad(uri, contentType, title, startMs,
           subtitleUri)        // contentType IGNORED,
                               // deprecate in docs, remove
                               // next contract major
  castPlay/Pause/Seek(ms)/SetVolume(0..1)/Stop()
  castState() -> CastState(connected, deviceId,
      deviceName, playerState, positionMs, durationMs,
      volume(-1 unknown), errorCode, error)
Additive candidates (only if needed): CastDevice.type,
CastState.stage. Permission "cast" gates all; without it
no-op/false + E_PERMISSION in state.

================================================================
## 16. Verification BEFORE coding (unknowns, in order)
================================================================

V1. VLC Android clone: RendererDelegate.kt exact
    lifecycle/multicast; PlaybackController renderer +
    media creation for content:// (path/fd conversion);
    VLCOptions full libOptions list. Copy, don't guess.
V2. libvlc 3.6.5 bindings in tree: MediaPlayer.Event
    constants (VolumeChanged name), RendererItem fields
    (name/displayName/type/host), setRenderer signature,
    Media fd-path support. javap/strings on AAR/jar.
V3. Host main LibVLC creation: options list, instance
    sharing safety, where created, lifecycle. §4 decision.
V4. content:// -> /proc/self/fd route in libVLC: search
    VLC Android source for fd usage; if absent, cache-copy
    route decision (§6) BEFORE writing resolver.
V5. SMB userinfo URI in libVLC cast instance: VLC Android
    network media uri format; credential redaction points.
V6. Receiver volume semantics: player.getVolume/setVolume
    with renderer — VLC Android volume handling code.
Each V = read source, write finding into CAST_PLAN.md
decision record, then code that section. No V, no code
for that section.

================================================================
## 17. Test plan
================================================================

Unit (host+module, all must pass):
- State machine transitions/drops/gating/generation
- URI resolver scheme table + redaction
- Options exact strings vs VLCOptions.kt
- Pending request consume-once, retry reload
- Error taxonomy mapping (EncounteredError stage)
- Guard: no Google SDK/raw socket/server/transcode
  tokens in cast module+host cast files; icon in .nx;
  description wording; minHost; signature v2 validate
Build: release assemble, signer verify installs-over,
manifest no Cast SDK metadata, APK size sanity.
Device checklist (Neel, in order, screenshot diagnostics
on any failure):
1. Install host over previous + module over previous
2. Cast page: TV found, select, wording Selected not
   Connected
3. Picked screen recording (content://, portrait):
   Connecting -> Buffering -> Playing on TV, picture+
   sound, volume slider moves + TV volume changes,
   pause/play, seek, Stop (TV returns to home)
4. Local MP4 <=1080p direct; MKV SMB file; SMB folder;
   stream URL; player-button handover with position;
   .vtt sidecar subtitles visible
5. Error cases: no TV (Wi-Fi off guide), device lost
   mid-play, corrupt file honest error, retry works
6. UI: White/Dark/Dimm, slider thumbs 0/100, no ghost
   overlap, dialog close keeps playing, page controls
   sync with dialog
7. Long file 30min+: no freeze, position tick, seek far

================================================================
## 18. Risks / honest limits
================================================================

- sout conversion 4K/HEVC: slow start, battery, heat;
  buffering wording honest, no fake progress %.
- Receiver quirks per TV firmware: volume mapping,
  subtitle rendering, seek accuracy may vary.
- fd URI route unproven until V4/device test.
- SMB credentials in URI memory only; never logged/
  persisted by cast code (saved login store existing).
- DRM impossible. Custom headers impossible. Vault no.
- Discovery depends multicast/Wi-Fi AP isolation off.
- One session, one TV, one file at a time by design.

================================================================
## 19. Acceptance criteria (done means all)
================================================================

A1. Screen recording picked file plays on Neel's TV with
    sound, controls, volume sync, Stop. (The original
    failing case, end to end.)
A2. SMB MKV + local MP4 + URL + player handover play.
A3. No fake Connected, no code-3/octet-stream/engine=
    google anywhere in UI/diagnostics.
A4. Every failure in checklist shows taxonomy wording +
    diagnostics stage; retry from error works.
A5. Tests §17 pass, guard tokens clean, module v2 signed
    icon inside, host release installs over previous.
A6. No fallback engine code exists in tree (grep proof).
A7. CAST_PLAN.md decision record updated with §4/§6
    choices + evidence; this plan checked off section
    by section in delivery report.

================================================================
## 20. Build order when Neel says build
================================================================

1. V1-V6 verification, decision record.
2. Host: CastError, CastStateMachine, CastUriResolver
   + unit tests.
3. Host: CastVlcEngine rewrite per §5/§7/§8/§9 + bridge.
4. Module: request/pending/wording/UI/diagnostics §13.
5. Kit/docs sync, guard tests, full test run.
6. Build host release + module .nx, verify signer/
   validate, deliver with §17 device checklist.
No step skipped, no engine substitution mid-build. If a
step proves impossible, STOP, report evidence + which
section, wait Neel word — do not invent fallback.

================================================================
## 21. Amendment 2026-12-23 — 5.4.8/code91 + cast-2.3.1
================================================================

Device evidence on 5.4.7/cast-2.3.0 (picked file): TV showed
"fd://118", blank, no video; diagnostics loading ->
buffering -> playing -> buffering -> paused; volume
known=0 and the module slider never synced; paused reported
connected=false. Root causes + fixes, same single route:

R1. fd MRL (supersedes §6 step 3). §6 chose Media(fd) for
    content://; VLC Android actually resolves picked media
    to a real path first (FileUtils.getUri ->
    MediaUtils.getContentMediaUri, MediaStore DATA column)
    and only falls back to fd:// when no path resolves.
    An fd MRL carries no filename/extension, so the sout
    chromecast chain could not name the stream and the
    receiver displayed the raw MRL with no picture. The
    title also never reached libVLC: LoadParams.title was
    dropped by the engine (bindings have no setMeta).
    Fix: content:// -> readable real path (DATA column, or
    external-storage/downloads document id), else copy to
    app cache under the picked file's real name+extension
    and cast that file path; copy deleted on stop/error/
    end/new load, day-old crash leftovers swept. Media
    gets :meta-title=<filename> (option verified in
    libvlc 3.6.5 native strings). SMB/URL/local unchanged.
    Load timeout now starts at play(), not load start, so
    a large cache copy cannot trip the 30 s receiver-start
    timeout. Subtitle content sidecars resolve identically
    (named path, no fd slave).
R2. Volume (§9). getVolume() returns 0 before the renderer
    audio output exists / receiver reports, and can stay 0
    (unreadable); 5.4.7 accepted it as known=0 and every
    poll overwrote the slider, so dragging snapped back.
    Scale: slider 0..1 <-> libVLC 0..100 for a receiver
    (libVLC 0..200 is local boost; >100 clamps, never sent).
    New pure CastVolume: unknown until a real >0 read, a
    user set, or a 0 read after a real read (remote mute);
    a 0 read never overwrites a user-set value; last
    known/user value re-applied on the next load (fresh
    player per load) within the session only. Module
    slider is draggable while volume is unknown (parked at
    last known), so an unreadable receiver can still be set.
R3. Paused state (§7). connected() was buffering/playing
    only; paused now connected=true (session still live).
    Added buffering-from-paused (resume) and
    paused-from-loading rows; playing->buffering->paused
    was already legal and is now test-pinned.
Versioning: host 5.4.8/code91 (installs over 5.4.7, same
signer), cast-2.3.1/code20 minHost 91 — the fixes live in
the host, so the module must not install on 5.4.7.
Not device-verified: §17 checklist item 3 is the proof —
picked file shows its filename on the TV with picture +
sound, volume slider reflects/sets TV volume, pause keeps
connected=true in diagnostics.

================================================================
## 22. Amendment 2026-12-23 — 5.4.9/code92 + cast-2.3.2
================================================================

Evidence: sout err9 on a portrait 1220x2712 screen
recording; volume known=50 bluff; ghost overlap on module
page / dialog transitions. VLC app casts seamlessly on the
same TV, so the libVLC route is proven and the gaps were
our integration. This amendment is a line-by-line diff of
VLC Android (vlc-android checkout b34e21f: VLCOptions.kt,
PlayerController.kt, PlaybackController.kt,
RendererDelegate.kt, VLCInstance.kt) vs NexPlayer cast,
with every gap closed or explicitly justified. Note the
checkout is VLC4-era; where 3.6.5 semantics differ
(setHWDecoderEnabled, parse flags) the 3.6.5 behaviour is
the one matched.

A. Sout err9. Quality 2 / passthrough (instance false,
media true) / sout-keep / http 8010 were already exact
VLC (8010 is libvlc's sout-chromecast default; neither
app sets a port). Divergences removed: forced
--avcodec-hw=any + setHWDecoderEnabled(true,true) (force
ends the codec list in ",none"; MediaCodec direct-render
frames cannot feed the transcode scaler), caching floors
5000/3000, forced --aout. Now: no avcodec-hw (AUTOMATIC),
setHWDecoderEnabled(true,false) + :no-mediacodec-dr /
:no-omxil-dr always, network-caching only if pref>0, no
file-caching, no aout. Renderer-before-media and
FetchLocal parse kept (now for network media too, below).

B. Log capture. No Java log API in libvlc 3.6.5 bindings.
Cast instance always file-logs to cache/cast-vlc.log
(PlayerEngineChunk pattern: --verbose=-1, --file-logging,
--logmode=text, --log-verbose=2, --logfile=...), truncated
at instance creation. On EncounteredError (and load
timeout) the engine reads the last 64 KB, CastLogTail
keeps chromecast/sout/transcode/error lines, redacts SMB
userinfo/secrets, caps 12 lines/1500 chars, appends to
the error detail; module logs it whole in diagnostics
(CastLog via state.error), shows line one as status/toast.

C. Volume truth. Receiver volume is UNREADABLE in 3.6.5;
getVolume() is local software volume and sout pushes the
internal volume to the receiver. Poll authority deleted:
reported = user-set only, else -1 unknown; no remote-mute
inference; no re-applying a polled value; internal volume
pinned to 100 before load (VLC Android parity) unless the
user set a value this session. Module slider: unknown =
no 50 park, no % label, "Cast volume"; after drag
"Cast volume · sent N%". Diagnostics: volume sent=.

D. Ghost overlap. BottomNav.attachHidden for
ModuleScreenActivity (insets + instant GONE only; skips
animateContentIn/lastShown/stranded-go), showBarAnimated
instant (cancel, alpha 1, translationY 0, VISIBLE),
ModuleScreenActivity singleTop (+onNewIntent), cast
dialogs single-instance, remote deferred to picker
dismiss/post (pick also posted after dismiss), transparent
window background before show on both dialogs, picker
heading/close inside the one rounded tree, uiListener
cleared only by its owner.

E. VLC diff table (VLC behaviour | ours before | now):

1. Instance: ONE singleton LibVLC for local+cast, options
   built once (VLCInstance) | dedicated cast instance,
   released when idle, prefs re-read | KEPT dedicated
   (cannot close: local player lives in activity chunks
   behind the module boundary; merging would put cast
   inside the local player's lifecycle). Mitigation:
   option/lifecycle parity below; only the cast instance
   ever binds sout/http 8010; phone pauses on cast playing.
2. Player: ONE long-lived MediaPlayer (PlayerController),
   setMedia per load, restart only on crash/pref | fresh
   player per select AND per load | ONE player per
   session, reused for load/retry/replay; released at
   stop/device-lost/idle only.
3. Renderer switch: setRenderer(item) live on the playing
   player, orthogonal to playback | select mid-play made
   a fresh player, state reset to selected | live switch
   while buffering/playing/paused, state/volume carry.
4. Renderer set at player creation + before media |
   before media | same, re-asserted in ensurePlayer/load.
5. Options: --stats, --subsdec-encoding="", soxr,
   time-stretch, skiploop/skip-frame/idct 0,
   --audiotrack-session-id=<generated>,
   freetype size/bold + color/opacity/background/shadow/
   outline defaults, keystore pair, -vv (verbose default
   on), passthrough instance pref default false, quality
   2, sout-keep, custom options AFTER sout-keep,
   --smb-force-v1 (pref default ON), --preferred-
   resolution=-1, no --aout (aout pref default aaudio =
   no setAudioOutput call), no --avcodec-hw, network-
   caching only if pref>0 (VLC pref default 0) |
   missing stats/subsdec/session-id/freetype defaults/
   preferred-resolution; custom before chromecast;
   forced aout + avcodec-hw; caching floors | all added/
   reordered/removed to match. Remaining deliberate
   diffs: (a) -vv -> file log at log-verbose 2 (same
   verbosity, captured for diagnostics); (b) smb-force-v1
   follows NexPlayer pref (default off, measured SMB3
   router; forcing v1 would diverge from the browsing
   engine that succeeded) — toggle on = VLC behaviour;
   (c) network-caching value is NexPlayer's pref (1500
   default) passed only when >0, VLC mechanism;
   (d) --hrtf-file skipped (ambisonic only, file not in
   our app; irrelevant to sout); replay-gain/soundfont/
   opengl absent = VLC defaults (off/absent/-1).
6. Media options: passthrough media pref default true,
   quality 2, :start-time ALWAYS (even 0), subtitle
   autoload default on (no :sub-language), HW automatic
   = no call in setMediaOptions but bindings'
   setDefaultMediaPlayerOptions ends at (true,false) in
   3.6.5; :no-*-dr only in decoding-only mode |
   start-time only >0; HW forced (true,true) in full
   mode; no-dr only decoding | start-time always;
   explicit (true,false) = VLC automatic end state;
   no-dr ALWAYS (deliberate sout-scaler protection,
   beyond VLC; direct-render frames cannot transcode).
   :no-sout-chromecast-video: this checkout adds it
   unconditionally at media level in PlaybackController
   (and instance level only for audio-only casting) —
   NOT copied: it disables chromecast video; audio-only
   is off by default in both.
7. Media creation: getFromUri(singleton, FileUtils.getUri
   (content -> MediaStore DATA path, else fd://)),
   retrieveMediaTitle (DISPLAY_NAME) for content, URI
   fragment #<META_TITLE long> only when >0 (DVD title
   id, not a filename), http-user-agent/cookie/dav1d
   options only when prefs set | named real path or
   cache copy (never fd, device-proven blank), meta-title
   filename | kept ours (fd fallback is the proven
   failure; cache copy is the same named-file shape VLC
   casts when DATA resolves); fragment not copied (no
   DVD title id exists here; filename travels via
   :meta-title + named path); no such prefs = VLC defaults.
8. Parse: startPlayback setMedia on IO, media.parse()
   (=FetchLocal) when hasRenderer, event listener swapped
   around setMedia, setEqualizer(null) when disabled,
   setVideoTitleDisplay(Disable,0), play() |
   ParseNetwork|FetchNetwork for network, no equalizer/
   title-display calls | FetchLocal always; equalizer
   null + title display disabled before play; parse
   off-main before setMedia+play on main.
9. Slaves: setSlaves AFTER startPlayback (media.addSlave
   for wrapper slaves, player.addSlave for repo slaves,
   media released inside setSlaves) | addSlave before
   parse/play | resolve off-main, addSlave after play(),
   then media release.
10. Volume: player volume is internal; restart() carries
    >100 boost only; no receiver read anywhere |
    polled getVolume as receiver truth, known=50 bluff,
    re-applied polled value | C above: user-sent only,
    pin 100 before load.
11. Discovery: RendererDelegate app-wide, NetworkMonitor
    connected->start / lost->stop+clear+renderer=null if
    not playing; all discoverers, retry 5x1s, items
    retained in LiveDataset; ItemDeleted only removes
    from list | on-demand (listener/session), retry 5x1s,
    multicast lock held, ItemDeleted = device-lost |
    network callback added: loss stops discovery, clears
    list, selected-not-playing = device-lost, playing
    left to sout; return restarts if wanted. On-demand
    kept (no app-wide multicast when cast unused);
    multicast lock kept (helps, VLC has none);
    device-lost on delete kept (honest session end).
12. Stop/end/error: stop() on same player, player kept;
    EncounteredError -> stopped state, same player next
    load | stop released player; error kept player |
    stop/device-lost release (session boundary, prefs
    re-read next session — see 1/2); error/end keep
    player for retry/replay on the same player.

Versioning: host 5.4.9/code92 (installs over 5.4.8, same
signer), cast-2.3.2/code21 minHost 92, official v2
signature, icon inside the .nx.
Not device-verified. Checklist: A1 screen recording
(portrait) plays with picture+sound; volume slider
unknown -> sent N% and TV volume follows drag; failure
diagnostics show the vlc-log tail; ghost transitions
(module page in/out, picker -> remote, remote close)
show one tree at a time.

## 23. VLC-style UX (host 5.4.9 + cast 2.3.2, same build)

Neel's order after the VLC video: the module's pick-a-file
flow is useless clutter; casting must work the VLC way.

### 23.1 Flow
- The Cast module's only entry point is a cast icon on Home,
  immediately beside Refresh, and only while the module is
  installed and its "Cast icon on Home" feature is on. No
  file-menu entry, no player button, no pick-a-file/URL flow
  (all deleted: CastCasting, CastSmbSource, CastRequest).
- Tap icon → **Displays** dialog (VLC's name): renderer list,
  selected renderer carries a check, **DISCONNECT** button
  shown only while a TV is selected/connected. Selecting
  stays in the dialog (check + DISCONNECT are the
  confirmation); selecting another TV mid-play live-switches.
- Select first, then play any file normally (SMB/local/
  content): the host routes playback to the selected
  renderer instead of local playback. The player surface
  shows "Playing on <TV>" with seek, play/pause (retry/
  replay after error/end), cast volume (unknown until sent,
  then "sent N%"), Stop (ends cast, leaves player) and
  Disconnect (ends cast, continues the same file locally at
  the cast position). Leaving the player (Back) keeps the
  cast playing, renderer still selected, like VLC.
- DISCONNECT with no player open clears the selection;
  normal play is local again.
- Module page is status/guide/diagnostics only (TV list,
  Now Playing remote, guide, diagnostics). Vault files
  never cast. Audio-player files are not routed (video
  player surface only).

### 23.2 Host genericity (no hardcoded cast module)
- New additive contract `NexModuleHomeActions` (permission
  "home-actions"): a module offers one Home header action
  (id, label, icon asset from its own signed package,
  feature id). `HomeModuleSlots` shows the first installed,
  feature-on module's action beside Refresh and dispatches
  taps crash-isolated. The icon comes from the .nx.
- Playback routing is permission-gated "cast":
  `PlayerCastMode` finds the first installed module holding
  it, asks its bridge state, and routes when a renderer is
  selected (selected/loading/buffering/playing/paused/
  ended/error). The host names no module id. The player's
  bridge listener uses its own key so it never replaces
  the module's listener.
- Plain local paths (no file://) are castable sources now —
  normal local play hands the player a path; the resolver
  already handled named paths.
- Module manifest: permissions ["cast", "home-actions"],
  one feature cast-home (default on). item-actions,
  player-controls, player-events and smb-login are gone
  with the flows that needed them; SMB resolution is
  host-side, so the pack script no longer needs SMBJ.

### 23.3 Ghost fixes, updated shape
- The old picker→remote dialog chain is gone, so the
  deferred-remote-show rule is superseded: there is one
  dialog (Displays), single-instance, transparent window
  background before show, uiListener cleared only by its
  owner, and the cast remote is the player overlay panel.
  §22 D's BottomNav.attachHidden / instant show / singleTop
  stand unchanged.

### 23.4 Not device-verified — checklist (supersedes §22 list)
1. Install host 5.4.9 over 5.4.8 and cast-2.3.2.nx over
   2.3.1 (minHost 92 refuses the old host).
2. Home shows the cast icon beside Refresh only with the
   module installed + feature on; no other cast entries.
3. Tap icon → Displays lists the TV; select it: check +
   DISCONNECT appear, dialog stays open.
4. Play an SMB file normally → casts; player shows
   "Playing on <TV>", pause/seek/volume/stop/disconnect
   work; volume starts unknown ("Cast volume", no %) and
   shows "sent N%" after a drag.
5. A1: portrait 1220x2712 screen recording casts with
   picture + sound (the err9 case).
6. Disconnect in the player → same file continues locally
   at the cast position; DISCONNECT in Displays → next
   normal play is local.
7. Force a failure: diagnostics carry the vlc-log tail,
   no SMB password in it.
8. Ghost transitions: Home → Displays → select → close;
   module page in/out; player cast overlay open, Stop,
   Disconnect — no double windows, no stranded bottom bar.

## 24. Crash-sequencing fix (host 5.4.12/code95 + cast 2.3.5)

Neel's 5.4.11/2.3.4 video: Displays + "Connected to
renderer" toast work; playing an SMB episode dims/hangs,
then "NexPlayer keeps stopping" — native crash, repeatable.
VLC Android casts the same TV/SMB file seamlessly.

### 24.1 Honest answer: adapted copy, not exact

The cast flow copies VLC Android's RendererDelegate /
RendererLiveData / PlayerController paths, but it is NOT
an exact copy of VLC's integration, and the module is not
the issue — the host lifecycle seams are. Divergences
that remain, and why:

| VLC Android | NexPlayer | Why / mitigation |
|---|---|---|
| One process-singleton LibVLC (VLCInstance) for local + cast; one service-owned player | Dedicated cast LibVLC + long-lived cast player; local player is activity-chunk-owned behind the module boundary | Single-instance merge would mean re-owning the whole local player (surface, tracks, resume, Vault) around a service singleton — a rewrite of working playback, not a cast fix. Mitigation: the two instances never overlap a load — local teardown completes (off main) before cast load starts; cast options mirror VLC's |
| PlaybackService owns playback; activity is a view | PlayerActivity chunks own local playback; cast overlay (PlayerCastMode) is a view over the bridge | Cast session itself is host-engine-owned and survives leaving the player, like VLC; only the panel is activity-scoped |
| Renderer selection is service state | Selection is host-engine state reached through the generic "cast" module bridge (permission-gated, no module named in host) | Module boundary is the product architecture; bridge is a thin gate + normalisation, engine is host code |
| stop() keeps the player; release only on restart/service death | stop/disconnect releases the cast player (session boundary, prefs re-read next session) | Kept from §22; release now follows PlayerController.release exactly (below) |
| setSlaves releases the media after adding slaves | Loaded media retained until replaced/stop/error/end | Deliberate crash-safety divergence: releasing right after play() while sout starts was a suspect; retention is refcount-safe |
| RendererLiveData.setValue releases+retains even for the same item | Same-item re-select is a no-op; new item retained before old released | Crash-safe equivalent, no momentary zero-ref |
| No persisted stage log | cast-stage.log (redacted, scheme only) + previous-session stage in snapshot/diagnostics | Native crashes leave no Java trace; this names the death stage on next launch |

### 24.2 Ranked root-cause suspects (all addressed)

1. Per-load `player.setRenderer(selected)` in
   ensurePlayer — VLC applies the renderer only at player
   creation and on renderer change; re-applying on every
   load restarts the sout chain natively. Now tracked
   (`appliedRendererId`): creation + actual change only.
2. Local engine teardown synchronous on the main thread
   in startCastPlayback (the dim/hang), with cast load
   able to overlap a still-releasing local LibVLC (two
   instances, one sout). Now listener-null/detach on
   main, stop/release/libVLC.release on a background
   thread, cast load from the completion callback,
   generation + finishing/destroyed + mode-identity
   guarded; panel shows "Connecting…" meanwhile.
3. `ready.release()` immediately after play()+slaves on
   main. Now retained as loadedMedia; previous media
   released only after the new setMedia succeeds, and at
   stop/error/end/timeout.
4. releasePlayer stop()-then-release on IO — VLC's
   PlayerController.release never stops: listener null,
   detach only if views attached, release current media
   (getMedia), player.release() on IO, isReleased-guarded.
   Copied exactly.
5. SMB `:smb-user/:smb-pwd/:smb-domain` media options
   added even when the URI already carried userinfo
   (comment claimed otherwise, code never checked).
   Now only when neither original nor resolved URI has
   userinfo. Values never logged.
6. Renderer retain/release: same-item double
   retain/release, old released before new retained,
   list-replacement could double-release the selected
   item. Audited/fixed (24.1 table).

Diagnostics: host appends+flushes each stage to
cacheDir/cast-stage.log (discovery-start, connect,
renderer-apply, load-submit/resolve-ok/set-media/
parse-start/parse-end/play with scheme only, player
events, stop, release, clean-shutdown on
stop/disconnect/device-lost). On engine start, a log
without the clean marker surfaces "Previous cast session
ended at stage X without a clean shutdown" in the
snapshot error text (errorCode 0); cast 2.3.5 logs
error-text changes so it lands in module Diagnostics.

### 24.3 Compatibility matrix

Sources × route (renderer selected; Vault never casts):

| Source | Cast route | Local route (no renderer / disconnect) |
|---|---|---|
| SMB (userinfo login) | Original URI to cast libVLC; no duplicate login options | Unchanged local engine |
| SMB (no userinfo, saved login extras) | `:smb-*` media options added | Unchanged |
| Local path / file:// | Named path to libVLC (sout serves/converts) | Unchanged |
| content:// | Real path or named cache copy (CastUriResolver), deleted on stop/end | fd path, unchanged |
| http/https/ftp URL | Original URI | Unchanged |
| .vtt sidecar | Slave added after play | Embedded/passed subtitles unchanged |

Versions / install-over:

| Pair | Result |
|---|---|
| Host 5.4.12/code95 over 5.4.11/code94 | Installs over (same release signer); data/settings/modules kept |
| Cast 2.3.5/code24 (minHost 95) on host 5.4.12 | Installs over 2.3.4; official v2 signature, icon inside |
| Cast 2.3.5 on host ≤5.4.11 (code ≤94) | Refused by minHost 95 with a clear message — install host first |
| Cast 2.3.4 on host 5.4.12 | Still runs (contract unchanged, additive only); diagnostics previous-stage line may not log until 2.3.5 |
| Module contract | Unchanged (contract 1, permissions cast + home-actions); no new host API |
| R8 keeps | Audited: every modules/host contract interface (ModuleHost, NexModule + PlayerControls/Browser/Settings/TrackActions/ItemActions/MediaInfo/NetworkSource/HomeActions) has a keep rule; guard test enforces |

Residual seam, stated plainly: disconnect-to-local starts
the local engine while the cast player's async release
may still be finishing (cast LibVLC itself stays alive,
like VLC's singleton). If a crash ever reproduces there,
the stage log will say so; sequencing that path too is
the next step, not a guess now.

Not device-verified. Checklist: install host then module;
Displays select TV; play SMB episode → casts (no dim/hang,
no crash); play a second episode / replay same file;
pause/seek/volume; Disconnect → local continues at cast
position; DISCONNECT in Displays → next play local; Stop;
if any crash occurs, reopen Cast page → Diagnostics shows
"Previous cast session ended at stage …".

## 25. All Cast code host-side; module only enables
## (host 5.4.13/code96 + cast 2.4.0/code25, minHost 96)

Neel's order: refactor so every Cast code path lives in
the host APK and the .nx module only enables it. This
supersedes the "module = UI + source resolution" split
above; the engine route (libVLC RendererDiscoverer +
setRenderer + sout chromecast, original URIs, no Google
SDK, no second engine) is unchanged.

### 25.1 Moved / deleted

Moved chunk-for-chunk from modules-src/cast into the host
package (neel.nex.player), no logic duplication:
CastDialogs (Displays), CastScreen (module page),
CastRemote (page controls + select watchdog + service
bridge), CastStateSync (bridge callbacks -> state),
CastUi, CastLog, CastUtil. The old module CastModule's
state/discovery/select/stop logic became the host
singleton CastHostState (bound to the enabler module id,
so palette/icon/service-slot/permission gate behave as
before). Already host-side and unchanged in role:
CastVlcEngine, CastBridge, PlayerCastMode, CastUriResolver,
CastStateMachine, CastError, CastVolume, CastVlcOptions,
CastLogTail, CastStageLog.

Deleted from the module: the seven files above. The
module is now ONE entry class (CastModule, ~110 lines)
implementing NexModule + NexModuleHomeActions: it
declares permissions ["cast", "home-actions"] and the
"cast-home" feature, offers the Home action
("cast", "Cast to TV", cast.png, cast-home), carries the
icon inside the signed .nx (make_art.py icon.png +
assets/cast.png), answers the removal prompt, and stops
the host session through the contract on removal. No
discovery, UI, state or playback logic. Official v2
signature, nxpack validate.

### 25.2 Gating (dormant otherwise)

Host Cast exists only while a module declaring that
enabler contract is installed AND its "cast-home"
feature is on. The host names the permission/feature
contract, never a module id (CastHostState.enables /
enabledEnabler):

- Home cast icon beside Refresh: generic home-actions
  slot, feature-gated as before, icon bytes from the
  .nx; a cast-permission action is host-dispatched to
  CastHostState.openDisplays instead of module code
  (HomeModuleSlots.isCastEnabler). Every other module's
  action still goes to that module.
- Displays dialog: openDisplays re-checks the gate;
  dormant = no dialog, no discovery.
- Playback routing: PlayerCastMode.bridgeFor returns
  null when dormant, so normal play is local.
- Module page: host-rendered (ModuleScreenActivity
  intercepts the enabler); with the feature off it says
  Cast is off and does not discover.
- Feature toggled off mid-session: discovery stops and
  any session is stopped (no selected TV routing files
  with no icon to disconnect from). Module removal does
  the same from the delete path (CastHostState.
  moduleRemoved) plus the thin module's onRemove.

Compatibility: cast 2.4.0 on host <=5.4.12 is refused by
minHost 96 (old hosts expected module-side UI). Cast
2.3.5 on host 5.4.13 still works: the host intercepts
its icon tap and page, its bundled UI stays dormant,
routing uses the same feature gate. Module contract
unchanged (contract 1); R8 keeps audited for every
modules/host interface incl. NexModuleHomeActions and
ModuleHost$* nested types, verified in the release dex.

### 25.3 Crash audit: overlapping LibVLC instances

Root-cause suspect, now addressed: VLC Android has ONE
process-singleton LibVLC. NexPlayer had the SMB browse
instance (VlcSmb browseLib static, never released), the
DLNA instance (LanMedia lib static, never released),
the local player instance, and the cast instance. The
repeatable sequence — browse SMB folder, select TV,
play episode — started sout with browseLib + cast
LibVLC (plus LanMedia if DLNA was browsed) alive. 5.4.12
sequenced only the local player.

Fix (CastLibVlcGate): the static browse/DLNA instances
are released, sequenced off-main, before the cast
LibVLC is created (discovery thread) and again before
every cast load (load thread; the user may have browsed
since selecting). Release waits out any in-flight
browse/parse/list (lock order VlcSmb -> browse-chunk ->
state-chunk cannot deadlock; LanMedia refuses while
discovery handles or a list are active). During the
load window (load-submit until playing/paused/buffering
/error/end/stop/timeout/device-lost) browse/DLNA
instance creation is suppressed, so a thumbnail parse
behind the player cannot recreate an overlapping
instance mid-sout-start; it fails gracefully and the
next browse recreates it. Releasing browseLib loses no
SMB login (keystore file persists). Stage log gains
"browse-lib-released".

Residuals, stated plainly: the audio service's LibVLC
if music plays during a cast load (local video play has
the same overlap today); a DLNA discovery/list actively
in flight at cast load (LanMedia keeps its instance
rather than crashing DLNA); browsing SMB while a cast
is PLAYING recreates browseLib beside the cast instance
(VLC browses during cast on its singleton; here that
overlap returns, but never during the sout start).

Disconnect-to-local (the §24 residual seam) is now
sequenced too: the engine exposes a release latch for
the async cast-player release (CastBridge.
pendingReleaseToken/awaitRelease); a local start that
finds one pending waits it out off-main once (bounded
5 s) before creating the local LibVLC. This covers
player Disconnect, Displays DISCONNECT then play, and
module removal then play.

### 25.4 Landscape wait + surface callbacks

- Cast start bypasses the landscape wait
  (PlayerLayoutChunk.maybeStartPlayback): the up-to-2 s
  portrait wait exists so the LOCAL surface never
  attaches in a portrait window; a cast load attaches no
  local surface. Orientation is still requested for the
  cast panel; the portrait cover lifts at once.
- Local surface callbacks are disarmed in cast mode
  (PlayerStartChunk.startCastPlayback removes the
  SurfaceHolder callback and pending return-redraw) and
  guarded everywhere they could re-arm: surfaceCreated/
  Changed, observeVideoSurface, redrawAfterReturn,
  onResume and onConfigurationChanged all no-op while
  castMode is active. Re-arming happens on the next
  local attach.

### 25.5 Versions / install-over

| Pair | Result |
|---|---|
| Host 5.4.13/code96 over 5.4.12/code95 | Installs over (same release signer); data/settings/modules kept |
| Cast 2.4.0/code25 (minHost 96) on host 5.4.13 | Installs over 2.3.5; official v2, icon inside |
| Cast 2.4.0 on host <=5.4.12 | Refused by minHost 96 — install host first |
| Cast 2.3.5 on host 5.4.13 | Still runs; host UI intercepts, module UI dormant |
| No cast module / feature off | Dormant: no Home icon, no Displays, local play only |

Not device-verified. Checklist: install host then
module; Home cast icon beside Refresh only with module
installed + feature on (toggle feature off -> icon gone,
next play local; remove module -> same); Displays select
TV; play SMB episode -> casts promptly (no 2 s portrait
wait, no dim/hang, no crash); second episode/replay;
pause/seek/volume; Disconnect -> local continues at cast
position; DISCONNECT in Displays -> next play local;
Stop; browse SMB folder while cast plays, then play
another episode (still casts); if any crash occurs,
reopen Cast page -> Diagnostics shows the previous
stage (browse-lib-released / load-submit / set-media /
parse / play names where it died).

## 26. Deep inspection + shared LibVLC (5.4.14/code97 + cast 2.4.1)
Evidence: SMB click cast crash repeatable, VLC Android same
file/TV seamless. NexPlayer had browse/DLNA/local/cast
LibVLC instances; gate released browse/DLNA before cast
load (native release under possibly live objects). No
uncaught handler; stage markers missing click/route/
teardown; cast-vlc.log truncated on next discovery.
Fix: SharedLibVlc one instance for browse/DLNA/cast
(VLC singleton model, cast option superset, never
released in normal flow); gate releases removed;
uncaught handler persists stack to cast-stage.log;
route/teardown/media/play-return markers; previous
cast-vlc.log tail preserved in diagnostics.
Local player/audio instances remain separate (documented
residual). Not device-verified.

## 27. Renderer-apply diagnostics + VLC-exact load (5.4.15/code98)

Evidence: 5.4.14/2.4.2 install/connect/SMB browse OK;
episode click no TV playback; diagnostics "previous
session ended at stage=renderer-apply". Inspection:
renderer-apply was written in connect()->ensurePlayer()
before setRenderer with NO done marker, and
previousStage reported ANY non-clean last stage — so
select-TV-then-close-app read as death at
renderer-apply. It was not evidence setRenderer died,
and no load stage followed it in that session.
Fix: renderer-apply-done marker (connect + live
switch); previousStage reports only in-flight stages.
Load divergences from VLC removed: HW automatic = no
setHWDecoderEnabled call (NexPlayer pref "full" forced
HW into sout; VLC default automatic), :no-*-dr only
decoding mode, no volume pin-to-100 before play (only
user-set volume applied), subtitle slave via
player.addSlave after play (VLC setSlaves) not
media.addSlave. Player activity finish paths audited:
cast error/end stay in panel (Retry/Replay), finish
only Stop/Back/local end. Module unchanged: cast
2.4.2 thin enabler (minHost 97) runs on 5.4.15.
Not device-verified.

## 28. Cast stability round (host 5.4.17/code100 + cast 2.4.3/code28, minHost 100)

Base: host 5.4.16/code99 + cast 2.4.2 device-verified
working (libVLC renderer + sout, shared LibVLC). This
round changes presentation/controls only; the engine,
load path, routing and module boundary are unchanged
(all cast code host-side, disabled; the thin .nx only
enables). Rejected and NOT added: auto-next-episode
while casting, auto-reconnect after restart.

1. Portrait cast screen (PlayerCastMode + PlayerCastUi):
   full-screen portrait, never landscape (orientation
   re-asserts guard on castMode; disconnect restores the
   video orientation). Artwork (thumbnail frame, cast
   glyph tile fallback), title, filled cast icon + TV
   state line, seek bar with real played / -remaining
   from the 500 ms engine tick, -10 / play-pause / +10,
   Audio, Subtitles, Stop, Disconnect. No big panel.
   VOLUME UI REMOVED everywhere (cast screen + module
   page): receiver volume is unreadable, the old slider
   only ever showed a user-sent value — a fake control.
   The contract/engine setVolume stays for compatibility
   but nothing in the UI calls it.
2. Idle black: after 3.5 s without interaction while
   loading/buffering/playing the screen fades to black
   (VLC-style); playback continues, tap wakes, every
   control/seek resets the timer, pause/end/error wake.
3. Media notification (CastPlaybackService, new):
   mediaPlayback foreground service + MediaSessionCompat
   + MediaStyle — artwork, title, "Playing on <TV>",
   play/pause, -10s/+10s, real seek bar (metadata
   duration + state position/speed, ACTION_SEEK_TO to
   the engine), Output action opening Displays
   (CastDisplaysActivity trampoline), content tap
   reopening the portrait cast screen without reloading
   (EXTRA_CAST_REOPEN). Started only from cast load
   paths (foreground, legal FGS start); stops itself on
   ended/error/device-lost/idle/stop/disconnect; paused
   keeps it. Replaces the module dataSync proxy
   notification for Cast. It also saves the resume
   position from the tick (5 s throttle, HistoryStore),
   so resume saving continues after leaving the player.
4. Cast icon in every header (CastHeader): Home,
   Browser (Videos/Network/folders), Modules, Settings
   and back on the normal player top bar. Only while the
   enabler is installed + "cast-home" on. Outline mask
   (cast.png) when no TV selected, filled mask
   (cast-filled.png, new in cast 2.4.3, accent-tinted)
   while selected/casting; module signed PNGs fitCenter
   in padded buttons (no distortion), host vector
   fallback. Neighbour icon spacing tightened slightly.
   Player top-bar pick casts the current file at its
   saved position; DISCONNECT returns to local.
5. Send to TV in the file menu (ItemMenu, video only —
   audio routes to the local audio player and is never
   cast): connected casts that file directly via normal
   routing; not connected opens Displays and casts that
   file on pick (pendingAfterConnect, cleared on
   dismiss/disconnect). Resume + .vtt sidecar as Play.
6. Resume position saved during cast (existing
   HistoryStore mechanism, cast screen + notification
   service). Audio picker lists the engine's real
   tracks (CastBridge.audioTracks/setAudioTrack ->
   libVLC getAudioTracks/setAudioTrack; transcoding may
   buffer briefly on switch). Subtitle picker honestly
   says "Subtitles not yet supported while casting"
   (a same-name .vtt still rides the load, as before).

TV (NexPlayerTV 5.0.8/code56): platform MediaSession +
MediaStyle notification during TV playback
(TvMediaSession, television devices only, no new
dependency, no foreground service — TV playback pauses
on Home as before). Real title/duration/position/state
from the 500 ms updater; transport (play/pause/seek/
-10/+10/stop) drives the player; notification actions
reopen the singleTop player with an action extra.
POST_NOTIFICATIONS declared in the TV flavor manifest;
if the TV withholds it the session still publishes.

Install order: host 5.4.17 first, then cast 2.4.3
(minHost 100 refuses older hosts; cast 2.4.2 still runs
on 5.4.17 with the outline icon only). Same release
signer, installs over 5.4.16. Not device-verified yet:
portrait cast screen + dim/wake, notification seek/
output/reopen, header filled/outline on every page,
Send to TV both paths, audio switch while transcoding,
TV media card on the Haier.

## 29. Cast polish round (host 5.4.19/code102 + cast 2.4.5/code30, minHost 102)

Device evidence 5.4.18: notification seek bar scrub works,
+-10 buttons dead, Sending 0 always, info rows missing
size/bitrates/duration, codec "PART 10" noise, white UI
seekbar invisible (white-on-white drawable), status/nav
bars hidden on cast screen, returning to controller
restarted the video, seek buttons looked like Next.
Fixes: seek never bails on unknown duration (engine +
notification + white UI; clamp only when known); sending
speed from TrafficStats UID TX delta (libVLC sentBytes is
0 under sout), smart units 2s; listing file size plumbed
MediaItem->player->bridge->engine, duration seeded from
history, overall/video bitrate calculated size+duration,
clean codec names, Resolution line with 1080p/4K label,
Duration row; visible accent seekbar; status+navigation
bars visible on cast controller (immersive local only);
Displays "Open controller" button + re-opening the casting
file reopens controller without reload; 10s replay-arrow
buttons like local player, hold = continuous 10s steps
every 450ms until release. No TV, no push.

## §30 5.4.20 / cast-2.4.6 (24 Dec)
White cast UI: seek bar removed totally (notification seek bar stays), non-scrollable one screen, seamless transparent edge-to-edge status/nav bars, played/remaining/total from same engine snapshot as notification (info poll also merges snapshot). Sending speed bit units b/s -> Kb/s -> Mb/s at 1024 Kb. Play/pause optimistic transition + TimeChanged promotes buffering->playing; notification buffering publishes PLAYING so pause button shows (text still Buffering). Info rows omit unknowns; overall bitrate derived from demux/input stats, size/video derived from overall+duration/audio when listing/track values missing.

## §30 Polish 5.4.21 / cast-2.4.7 (24 Dec 2026)
- Overall bitrate + File size rows removed from cast info
  (values still derived internally for video bitrate).
- Idle black screen after 5s (was 3.5s).
- Play/pause: clear icon flip with scale-dip + overshoot
  animation on paused/playing change.
- Info grouped in soft surface card; larger artwork,
  title ellipsis. Rest unchanged. Tests 628/628.

## §31 Major versions 6.0.0 / cast-3.0.0 (24 Dec 2026)
Host 6.0.0/code105, Cast 3.0.0/code33 minHost 105 (thin enabler,
contract unchanged — old modules keep working, verified by
contract keeps + .nx validation). Play/pause: touch-down firing,
optimistic icon/label flip in the same call (notification-style),
icon fade-out/swap/fade-in + spring dip; engine broadcast only
confirms, rapid taps toggle via optimistic stage. Idle black
5s -> 8s. Dead row() helper removed. VAPT kept + verified by
guard test (minify/shrink, debuggable off, v2+v3 signing, log
stripping, allowBackup/cleartext off) + Signature/InnerClasses
attributes kept for module reflection compat.

## §32 First-tap animation 6.0.1 / cast-3.0.1 (24 Dec 2026)
First play/pause tap animation skipped, later taps animated.
Causes: ic_play first decode ate the 90ms fade; engine
confirming broadcast re-ran updatePlayPause and cancelled the
optimistic animation with a static re-set. Fix: both icons
preloaded + animator warmed at screen build; shown/animating
icon remembered so same-target re-set is a no-op; optimistic-
confirm broadcasts skip updatePlayPause. Host 6.0.1/code106,
Cast 3.0.1/code34 minHost 106.

## §33 Cast icon live sync 6.0.2 / cast-3.0.2 (24 Dec 2026)
Device bug on 6.0.1: pause/resume from the notification left
the controller play/pause icon unchanged (and vice versa on
resume); first-play/first-tap animation still skipped. Icons
were effectively static, not live. Root causes, all host-side:
(1) stale sout events — after a pause command flipped the
engine to PAUSED and broadcast it, a queued Buffering/Playing
event (or TimeChanged promotion out of buffering) flipped the
machine back; the player was really paused so no correcting
event followed and both icons stayed "playing" (mirror bug on
resume with a stale Paused). First tap after cast start hit
the same race while buffering events were still arriving, so
the icon flipped straight back and the animation looked
skipped. (2) The controller kept an optimistic stage and
skipped rendering the confirming broadcast, suppressed the
first-render animation (lastPlaying==null), and dropped
nested snapshots instead of queueing them. (3) Broadcast
dedupe starved late registrants: while paused the position
is frozen, so every tick key was identical and a reopened
controller / restarted notification service never received
the snapshot. (4) The notification service skipped listener
re-registration when its bridge survived stopSelfClean, so
it stopped receiving snapshots entirely. (5) The icon
animator kept no reference and gated on a shown-icon map, so
an overwritten icon could never heal.
Fix — live state renderer/loader, engine snapshot is the
single source of truth: CastLiveState derives playing/icon/
label for BOTH controller and notification from the snapshot
stage; its Renderer tracks the displayed icon and animates
EVERY displayed change, first render and external
(notification/media-session) changes included, same-icon
re-renders are no-ops that never cancel a running animation.
PlayerCastMode renders every snapshot through it (broadcast,
prepare, 2s info poll, resume resync, snapshot loaded right
after a tap command — tap target confirms as no-op or is
corrected animated; no optimistic stage). Nested snapshots
queue + replay. CastPlaybackService re-registers on every
start/command and publishes the loaded snapshot after every
transport command. Engine: CastIntentLatch (5s) ignores
contradicting stale Playing/Buffering/Paused events after a
play/pause command (confirming events apply but do not clear
the latch — the stale event can land after them) and
force-broadcasts the real snapshot; registration
force-delivers the current snapshot to the new listener
(gate force bypasses dedupe, never reentrancy). One owned
animator per button, previous listener-stripped before
cancel so its end can never swap back; both icons preloaded
per button. Architecture unchanged: all Cast code host-side
disabled, cast .nx thin enabler only; contract unchanged,
old modules (Vault etc) keep working, R8 contract keeps
verified in release dex; VAPT kept. Host 6.0.2/code107
(installs over 6.0.1, same release signer), Cast 3.0.2/
code35 minHost 107, official v2, icon inside, nxpack
validate OK. Unit tests 639/639 (11 new: live renderer,
intent latch, gate force). Not device-verified. Checklist:
install host then module; cast a file — first play animates
play->pause icon; controller pause/resume animates and
notification icon flips with it; notification pause/resume
animates controller icon with it (controller open, and on
return after backgrounding); rapid pause/resume both ways
never leaves a stale icon; reopen controller while paused
shows play icon; seek +-10, Stop, Disconnect unchanged.
