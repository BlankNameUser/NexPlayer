# Cast plan — VLC Android's Chromecast, copied (5.4.6 / Cast 2.2.0)

Neel: "Why not pick and paste exact Chromecast as vlc? As it
is instead our own version." Done. No own protocol, no own
conversion, no Google SDK.

## Audit: exact VLC flow vs our deleted engine
VLC Android (workspace vlc-android clone):
- `RendererDelegate.start()`: every `RendererDiscoverer.list()`
  discoverer started, retry 5×1s, discoverers + items retained,
  discovery lives while app runs.
- `PlayerController.newMediaPlayer()`: `setRenderer(item)` on
  the fresh MediaPlayer, before any media.
- `VLCOptions.libOptions`: `--no-sout-chromecast-audio-passthrough`
  (pref default false), `--sout-chromecast-conversion-quality=2`
  (pref default), `--sout-keep`.
- `VLCOptions.setMediaOptions(hasRenderer)`: media options
  `:sout-chromecast-audio-passthrough=true`,
  `:sout-chromecast-conversion-quality=2`.
- Media is the ORIGINAL uri (file/content/smb/http);
  libVLC sout chromecast chain serves + converts as needed.

Our deleted CastVlcEngine gaps: matched Google-discovered
device by name, fed a phone HTTP chunk-server URL, no
`--sout-keep`, discovery on demand not retained. Google SDK
route then hit receiver codec/resolution refusal and own
MediaCodec conversion hit HW codec IllegalStateException.

## Route (one, deterministic)
1. Host `CastVlcEngine` = RendererDelegate + PlayerController
   + VLCOptions copied (GPL, NexPlayer already VLC-based,
   libvlc 3.6.5 carries chromecast sout + microdns renderer).
2. Module UI on top: device list from VLC discovery, pick
   TV, original uri load (SMB folder → first video resolved
   on phone, then smb uri with saved login userinfo),
   .vtt sidecar as subtitle slave, controls, one Stop,
   Diagnostics log.
3. Deleted: Google Cast SDK backend/deps/manifest, raw
   sender, probe/remux/transcode/MediaCodec conversion,
   LAN chunk server.
4. Errors name VLC stage; no fallback chain.

## Limits (honest)
- DRM cannot cast. Conversion of 4K/HEVC by libVLC sout can
  buffer + use battery. TV needs Chromecast built-in,
  same Wi-Fi. Not device-verified until Neel tests.

## Decision record — hard plan build (5.4.7 / code 90, 2026-12-23)

Neel approved building docs/CAST_HARD_PLAN.md ("Time to do
it"). Verification V1–V6 findings that decided the code:

- §4 LibVLC instance: **Option B** — dedicated cast LibVLC
  with the FULL option set PlayerEngineChunk.buildOptions
  builds from prefs (hw accel, audio out, deblocking,
  caching floor 5000, freetype, custom options) + VLC's
  chromecast options (--no-sout-chromecast-audio-passthrough,
  --sout-chromecast-conversion-quality=2, --sout-keep, the
  --keystore file_crypt,none + --keystore-file pair),
  --smb-force-v1 only when Prefer SMB1 is on, -v only when
  verbose logs are on. Not the bare 3-option instance, and
  the main player's instance is untouched (no local-playback
  regression surface). Per-playback --smb-user/--smb-pwd are
  not mirrored: cast SMB URIs carry the saved login as
  userinfo, which libVLC reads itself.
- §6 content://: openFileDescriptor("r") ->
  Media(libVLC, pfd.getFileDescriptor()), descriptor held
  until stop/error/new load (same as the local player's
  createMedia). Content subtitle slave = fd://N, held the
  same way. No MediaStore path guessing, no cache copy.
  SMB goes through SmbHostResolver.toVlc with userinfo kept;
  credentials are redacted from every error/log string.
- Media: parse() before setMedia/play; setHWDecoderEnabled
  per HW pref (full/decoding true, disabled false, auto =
  no call), decoding adds :no-mediacodec-dr/:no-omxil-dr.
- Volume: no VolumeChanged event in the 3.6.5 bindings —
  getVolume() polled on the 500 ms tick (buffering/playing/
  paused) and on transitions; -1 stays unknown.
- RendererItem: name/displayName/type/flags; id = name|type;
  items are NOT retained.
- Discovery: MulticastLock ("nexplayer-cast", not
  reference-counted) + CHANGE_WIFI_MULTICAST_STATE; failure
  resets flags so the next start retries; shutdown when the
  screen closes with no session (lock + instance released,
  prefs re-read next start).
- Selected != connected: connected only while the player
  reports buffering/playing. State machine + generation
  counter (CastStateMachine) replace CastLoadGate (deleted).
  Load timeout 30 s -> E_LOAD_TIMEOUT. Errors are the §11
  taxonomy (CastError code + stage); contentType is ignored
  and deleted from load params/UI wording.
- Contract additive only: CastDevice.type, CastState.stage
  (old constructors delegate). Host 5.4.7/code 90 because
  only the host carries the renderer/resolver/state machine.
- Removed: GMS MediaNotificationService manifest entry and
  the GMS/MediaRouter proguard keeps (no Google SDK bundled).

Not device-verified until Neel runs the §17 checklist; the
original failing case (picked portrait screen recording,
content://) is acceptance A1.
