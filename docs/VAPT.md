# NexPlayer 5.0.21: VAPT readiness and tester handoff

Date: 13 Dec 2026, updated 14 Dec (minSdk 24; merged Neel's 5.0.21 module system) · Branch: `feature` · App: `neel.nex.player` 5.0.21 (versionCode 76)

The hardening below was first done on 5.0.6 (commit `055318c`), then Neel's 5.0.21 (modular host, Vault, Themes, SMB server module) was merged on top. Section A7 covers what the merge added.

This document has two parts:

- **Part A** is for us: what was hardened, how to build, and the checks before handing over.
- **Part B** is the handoff note for the VAPT vendor.

Standard used: [OWASP MASVS](https://mas.owasp.org/MASVS/) control groups (STORAGE, CRYPTO, AUTH, NETWORK, PLATFORM, CODE, RESILIENCE). Use the [OWASP MAS Checklist](https://mas.owasp.org/checklists/), which links each requirement to its [MASTG](https://mas.owasp.org/MASTG/) test. Platform risks follow [Android's security risk catalogue](https://developer.android.com/privacy-and-security/risks).

---

## Part A: Readiness (internal)

### A1. Build lock-down (done)

| Item | Setting | Where |
|---|---|---|
| Not debuggable | `debuggable false` on `release` and `vapt` | `app/build.gradle` |
| Shrink and obfuscate | `minifyEnabled true`, `shrinkResources true`. App code is obfuscated; libVLC (JNI), jcifs-ng, SMBJ, BouncyCastle and Tink are kept whole | `app/build.gradle`, `app/proguard-rules.pro` |
| Logs stripped | `Log.v/d/i` removed by R8. `Log.w/e` stay but go through `SecUtil.redact`/`NexLog` | `proguard-rules.pro` |
| Cleartext blocked | `usesCleartextTraffic="false"` plus a network security config with `cleartextTrafficPermitted="false"` | manifest, `res/xml/network_security_config.xml` |
| Only system CAs trusted (release) | `<certificates src="system"/>` only | same |
| Backups off | `allowBackup="false"`. Exclusion rules kept for Android 12+ device-to-device transfer, now also excluding `subtitle_module.xml` | manifest, `res/xml/backup_rules.xml`, `res/xml/data_extraction_rules.xml` |
| Exported components | Only `MainActivity` (launcher) and `OpenWithActivity` (Open-with trampoline). Every other activity, service and provider is `exported="false"`; the library `ProfileInstallReceiver` is removed (`tools:node="remove"`) | manifest |
| No secrets in code | Searched: no API keys, passwords or server IPs. The OpenSubtitles key is entered by the user and sealed with the Keystore | n/a |
| SDK levels | `targetSdk 34`, `minSdk 24` (raised from 23 on 14 Dec: Android 6 gets no security updates) | `app/build.gradle` |
| Signing | v2 + v3 only. v1 is off (`enableV1Signing false`) because every Android 7+ device verifies v2, so there's no Janus exposure | `app/build.gradle` |

### A2. Code fixes made for VAPT (this round)

| # | MASVS | Fix | Files |
|---|---|---|---|
| 1 | PLATFORM | **Tapjacking:** touches are dropped while another app's overlay covers a screen or dialog where a password or API key is typed (`filterTouchesWhenObscured`) | `SecUtil.guardSensitiveWindow`, `SmbSetupActivity`, `ModulesActivity`, `FileOps` (sign-in dialog), `BrowserAutoplayChunk` (sign-in dialog) |
| 2 | STORAGE | **Screenshots of credential screens:** `FLAG_SECURE` on those same windows in release/vapt builds. Debug builds still allow screenshots for testing | same |
| 3 | CODE | **Subtitle download limits:** link must be HTTPS; download capped at 10 MB; zip extraction capped at 10 MB and 200 entries (zip-bomb guard). Zip entry names are never used as paths (zip-slip safe) | `SubtitleModuleApi` |
| 4 | CRYPTO | **Weak hash:** thumbnail cache names use SHA-256 instead of MD5 (scanners flag MD5) | `ThumbnailLoader.diskFileName` |
| 5 | STORAGE | **Backup:** subtitle module prefs (sealed API key, username) excluded from backup and transfer | backup rules |
| 6 | NETWORK | **Testing build:** a `vapt` build type that trusts user CAs so testers can proxy HTTPS | `app/src/vapt/res/xml/network_security_config.xml` |

Guard tests: `VaptHardeningTest` (9 tests). After the 5.0.21 merge and the module-signing fix (6 more tests in `NxPackageTest`) the suite has 164 tests: 161 pass. The 3 failures also fail on Neel's untouched `neel/feature`, so the merge didn't cause them:

- `SmbServerGuardTest.packScriptAndArtwork`: `modules-src/smbserver/assets/icon.png` and `banner.png` aren't committed.
- ~~`SubtitleModuleGuardTest.playerButtonGatedAndAutoSelect`~~: removed with the dead subtitle classes (17 Dec, Phase 3.1); the code now lives in the subtitles module.
- `SmbProtocolTest.traversalAndAdsRefused` (symlink escape): fails only on Windows, where `File.getCanonicalFile()` doesn't follow symlinks. On Android/Linux the guard works. `Path.toRealPath()` would make it portable.

Already in place from 5.0.2 (Neel's security set), worth pointing testers at:
- **Saved logins:** AES-256-GCM, key held in the Android Keystore (`SecretStore`), never stored in plain text.
- **Home-network gate:** a saved login is only sent automatically on the same network it was saved on (gateway IP and MAC).
- **Open-with trampoline:** strips every internal extra before forwarding.
- **Updates:** the downloaded APK is checked to be the same package with the same signer before install, and checked again when you tap Install. 5.1: this is the Updates module; the check runs in the host (`installAppUpdate`), so the module can install nothing else.
- **Copying:** path traversal and symlinks are blocked.
- **Diagnostics:** kept private and redacted; the clipboard copy is marked sensitive.

### A3. APK size (done)

| APK | Before | After |
|---|---|---|
| Universal release | 48.0 MB | **45.0 MB** |
| arm64-v8a release (most phones) | n/a | **25.3 MB** |
| armeabi-v7a release (older 32-bit phones) | n/a | **24.4 MB** |

- **What takes the space:** about 85% of the APK is libVLC (one ~20 MB compressed copy per CPU type). It's already compressed (`extractNativeLibs="true"`).
- **What was done:** debug symbols stripped from the bundled `libc++_shared.so` (arm64 9.2 MB to 1.25 MB, via `ndkVersion`), ABI splits (one APK per CPU type, plus the universal one), and removing the unused BouncyCastle Picnic tables (~1.2 MB) and build metadata.
- **What's left:** BouncyCastle is kept whole (~1.5 MB of dex) because the SMB stacks load it by name. Trimming it would need device testing of every SMB path.

### A4. Before handover (to do)

1. **Device check on the `vapt` APK** (it's minified, so it catches R8 problems the debug APK can't):
   - local and SMB browsing, video and audio playback, copy both ways, Open-with, subtitle download, the update check.
   - SMB1 toggle off: playback never falls back to SMB1.
   - Open-with: a crafted intent with `smb_pass` extras is stripped.
   - Update: an APK signed by someone else is refused.
   - Sign-in dialog: a screenshot shows black (FLAG_SECURE) on the release/vapt build.
   - Open-with with bad input: a `file://` path with `../`, a `content://` URI of another app's private provider, a non-media MIME type. Each must fail cleanly (no crash, no read outside what the URI grants).
   - Install check: the APK refuses to install on an Android 6 device or emulator (minSdk 24).
   - **Modules on the minified build** (R8 keep rules added in the merge, untested on a device): install and open each official `.nx` (Vault, Themes, NexPlayer theme, SMB server). A module that fails to load here means a missing keep rule.
   - Vault playback goes through a `127.0.0.1` HTTP server; confirm it still plays with cleartext blocked (libVLC uses its own HTTP stack, so the network security config shouldn't apply).
   - `.nx` install: a tampered `.nx` (one byte changed) is refused; an update signed by a different key is refused; a community module shows the warning.
2. **Signing (done 13 Dec):** `release-signing.properties` + `release.keystore` sit in the project root (git-ignored). Release and vapt APKs verify with v2+v3 signatures (v1 dropped on 14 Dec with minSdk 24); signer `CN=NexPlayer, O=NexPlayer, C=BD`, cert SHA-256 `24659378…56bb8fda`, the same key as the shipped app (see `PHONE_FINAL_BUILD.md`).
3. **Scan:**
   - [MobSF](https://github.com/MobSF/Mobile-Security-Framework-MobSF) on the signed universal release APK.
   - `aapt2 dump xmltree <apk> --file AndroidManifest.xml` to confirm the final manifest.
   - OWASP Dependency-Check (or `./gradlew dependencyUpdates`) on the dependencies below.
4. **Freeze:** tag the commit (e.g. `v5.0.21-vapt`) and archive `app/build/outputs/mapping/release/mapping.txt` privately with it.
5. **Ask the vendor for their intake checklist** before building the final pair. Some want non-obfuscated builds or a rooted device, which changes Part B.

Dependencies to check for CVEs:

| Library | Version | Note |
|---|---|---|
| `org.videolan.android:libvlc-all` | 3.6.5 | media parsing is the largest attack surface |
| `eu.agno3.jcifs:jcifs-ng` | 2.1.10 | SMB browse/login |
| `com.hierynomus:smbj` | 0.14.0 | SMB copy engine (pulls BouncyCastle) |
| `androidx.security:security-crypto` | 1.1.0-alpha06 | alpha; read-only legacy import |
| `androidx.appcompat` 1.7.0, `core` 1.13.0, `media` 1.7.0, `recyclerview` 1.3.2 | n/a | n/a |

**CVE check (done 15 Dec 2026).** All 68 resolved packages of `releaseRuntimeClasspath` (direct and transitive) were queried against [OSV](https://osv.dev) (which includes the GitHub Advisory Database). One package had advisories:

| Package | Pulled by | Advisories | Action |
|---|---|---|---|
| `org.bouncycastle:bcprov-jdk18on` 1.79 | smbj 0.14.0 (1.79), jcifs-ng 2.1.10 (1.76) | CVE-2025-14813 (critical, GOST CTR keystream reuse), CVE-2026-8763 (critical, name-constraints bypass), CVE-2026-13506 (high, ASN.1 nesting-depth reset), CVE-2026-5598 (high, timing channel), CVE-2026-0636 (moderate, LDAP injection) | **Fixed:** `app/build.gradle` pins 1.87 with a dependency constraint (all five fixed in 1.85+). The SMB stacks use BC for NTLM/MD4/AES-CMAC, not GOST, LDAP or X.509 path checks, so none was reachable, but scanners flag the version |

No advisories for libVLC 3.6.5, jcifs-ng 2.1.10, smbj 0.14.0, security-crypto, tink-android 1.8.0, gson 2.8.9 or the AndroidX libraries at the time of the check. libVLC's native codecs are not covered by Maven advisories: VideoLAN security bulletins for VLC 3.0.x still need checking by hand before the freeze.

### A5. Builds

```
./gradlew testDebugUnitTest            # 164 unit tests (3 known upstream failures, see below)
./gradlew assembleRelease              # what users get (needs the release key to sign)
./gradlew assembleVapt                 # testing build: same code, trusts user CAs
./gradlew assembleDebug                # local testing only, never to testers
```

Outputs are in `app/build/outputs/apk/<type>/`, as `app-universal-*`, `app-arm64-v8a-*` and `app-armeabi-v7a-*`. With `release-signing.properties` in the project root (or one level up), `release` and `vapt` are signed with the release key (v2+v3). Without it, `vapt` uses the debug key and `release` comes out unsigned.

### A6. MobSF 4.7.2 scans: triage

| Scan | APK | Score | High | Medium |
|---|---|---|---|---|
| 1 (13 Dec) | release `385a6bdd…` | 48 | 3 | 12 |
| 2 (13 Dec, after the fixes below) | universal release `869354fc…` | 49 | 3 | 11 |
| 3 (14 Dec, 5.0.21 merge) | 5.0.21 universal release `16697c08…` (minSdk 24, v2+v3, modules) | 45 | 3 | 15 |

Scan 2 removed the `ProfileInstallReceiver` Medium and the APKiD "Resources Confusion" flag. Scan 3 confirmed the Janus Medium is gone (v1 off, 0 certificate warnings). The minSdk High stays, now naming Android 7.0, because MobSF flags anything below API 29. The score fell 49 to 45 and Mediums rose 11 to 15 because the 5.0.21 merge added five exported components (`MainActivity` now counted, three launcher aliases, `NxInstallActivity`), all by design (B5). No new finding is in app logic, and MobSF raised no dynamic-code-loading finding for `ModuleLoader`.

Most of what remains sits inside the bundled libraries (jcifs-ng, SMBJ, libVLC, BouncyCastle), which the app can't change, or is a false positive. Obfuscated class names below were resolved with `mapping.txt` from the build each scan used (scan 2 names for 5.0.6, scan 3 names for 5.0.21; R8 renames classes between builds).

| MobSF finding | Severity | Verdict | Action |
|---|---|---|---|
| minSdk 23: installable on unpatched Android 6 | High | Real (policy) | **Reduced 14 Dec:** `minSdk 24` drops Android 6. MobSF flags anything below 29, so the finding remains (scan 3 confirmed). Residual R12 |
| Weak hash / weak encryption in `jcifs/util/Crypto`, `jcifs/pac/kerberos` | High | Protocol-mandated | NTLM/SMB *require* MD4, HMAC-MD5 and RC4; library code. Residual R13 |
| arm64 `libc++_shared.so`: no stack canary | High | Library (NDK prebuilt from libVLC AAR) | Can't be rebuilt here. Its debug symbols are stripped. Residual R14 |
| Janus (v1 signature) | Medium | Real while v1 was on | **Fixed 14 Dec:** v1 signing off with minSdk 24 |
| `OpenWithActivity` exported | Medium | By design | Trampoline (B5); bad-input checks in A4 |
| `MainActivity`, `LauncherDefault`, `LauncherShuriken`, `LauncherCloud` exported (scan 3) | Medium | By design | Launcher entry points; the aliases are the selectable app icons (`ThemeLauncher`). No extras are trusted (B5) |
| `NxInstallActivity` exported and BROWSABLE (scan 3) | Medium | By design | Opens `.nx` files; every package is signature-checked and non-official keys need explicit consent (A7). Bad-input checks in A4 |
| `ProfileInstallReceiver` exported (DUMP) | Medium | Library | **Fixed:** removed from the manifest |
| Trusts system certificates | Medium | Expected | Residual R7 |
| External storage read/write | Medium | By design | Residual R1 / R9 |
| Temp files (`createTempFile`) | Medium | False positive | Both are in the app-private cache (`ApkIconLoader`, `ThumbnailLoader`; scan 3 `s0/i`, `s0/S3`) |
| Insecure random | Medium | Library | `java.util.Random` in SMBJ/jcifs config, not used for keys; app secrets use Keystore |
| MD5 / SHA-1 (jcifs PAC) | Medium | Library | Kerberos PAC verification; app code has none (thumbnail key moved to SHA-256) |
| IP address disclosure | Medium | False positive | Protocol constants in jcifs/SMBJ; in app code (`s0/D2` = `SecUtil`, scan 3 `s0/U2`) only `"0.0.0.0"` |
| Hardcoded secrets / "private key" strings | Medium | False positive | PEM headers (libssh2 in libVLC, SMBJ), BouncyCastle elliptic-curve and DH constants, UI strings ("Username", "Password", "(guest)"). Scan 3 adds `029233af…`, the SHA-256 *fingerprint* of the official module public key (pinned on purpose, A7). No real key is in the APK |
| Native libs without FORTIFY | Medium | Library | libVLC/NDK prebuilts |
| Abused permissions: `REQUEST_INSTALL_PACKAGES`, `MANAGE_EXTERNAL_STORAGE` | Info | By design | APK install from SMB shares and self-update; file manager. Residuals R1 and R2 |
| APKiD "Manipulator: Resources Confusion" | n/a | Build artefact | **Fixed:** resource path shortening off (`android.enableResourceOptimizations=false`) |
| APKiD "Anti-VM: Build.FINGERPRINT" (scan 3 adds `Build.MANUFACTURER`), "anti_hook" in libvlc.so | Info | Library | androidx/libVLC device checks, not anti-analysis |
| Permissions `USE_BIOMETRIC`, `USE_FINGERPRINT` (scan 3) | Info | Library | Merged from `androidx.biometric` for the Vault unlock; `USE_FINGERPRINT` is the deprecated pre-API 28 alias. See R15 |
| Behaviour: location (`p004f/v`) | Info | False positive | AppCompat's automatic night-mode manager (`AppCompatDelegateImpl$AutoBatteryNightModeManager`, `TwilightManager`). No location permission is held |
| Behaviour: SMS inbox, hide app icon (`S/b`, `S/g`) | Info | False positive | androidx ProfileInstaller (`DeviceProfileWriter`, `ProfileInstallerInitializer`) |
| Behaviour: hide app icon (`s0/O3`, scan 3) | Info | By design | `ThemeLauncher` enables one launcher alias and disables the others when the user picks an icon theme. The app always keeps exactly one launcher entry |
| Behaviour: WiFi info, network ID, IP address (`s0/I1`, scan 3) | Info | By design | `HostBridge.networkState` reads the device's own LAN address so the SMB server module can bind to it (A7) |
| Behaviour: compressed bitmap to JSON (`s0/S0`, scan 3) | Info | False positive | Generic rule on `FileCopier`; no bitmap is serialised to JSON |
| Behaviour: SMS/call log/calendar queries (`s0/G0`, `s0/R0`) | Info | False positive | Generic `ContentResolver` rule on `DataWipe` and `FileCopier`, which query MediaStore. No SMS, call-log or calendar permission is held |
| Behaviour: write file after Base64 decoding (`s0/R0`) | Info | Known | `DataWipe.decodeBase64` parses the user's own settings file; R8 merged it into this class. `SecretStore` uses Base64 only for its own encrypted values |
| Clipboard (`s0/G0`; scan 3 `s0/H0`) | Info | Known | `DataWipe` diagnostics clip, marked sensitive (API 33+) |
| Logging | Info | Known | `Log.v/d/i` stripped; remaining `w/e` are redacted (R10) |

### A7. Merged 5.0.21 module system: security notes

Neel's 5.0.21 adds `.nx` modules: zip packages with `manifest.json`, `classes.dex`, artwork, the author's public key and a `SHA256withRSA` signature. They are built outside the APK (`tools/pack-*-nx.sh`, signing keys outside the repo) and loaded at runtime.

| Area | How it works | Where |
|---|---|---|
| Code loading | `DexClassLoader` per module; the file is copied to `files/modules/<id>.nx` (app-private) and made read-only (Android 14 rule) | `ModuleLoader` |
| Integrity | Signature and contract version checked on install **and every load**; 64 MB cap; author key fingerprint pinned per module id, so an update signed by another key is refused | `NxPackage.parseAndVerify`, `ModuleLoader.install` |
| Entry boundaries (fixed 14 Dec) | The v1 signature covers the entries joined end to end, without names or lengths, so bytes could be moved from one entry to the next (or an asset renamed) and still verify. **Fixed in two layers:** (1) every package is shape-checked: dex size and Adler-32 match the header, each PNG ends exactly at `IEND`, each JPEG at EOI, and the manifest is one JSON object; (2) optional **signature v2** (`signature-v2.bin`) signs each entry's name, length and SHA-256. When v2 is present it decides; `"signing": 2` in the manifest makes it mandatory, so stripping it is refused. Covered by 6 new unit tests (`NxPackageTest`). What v1 packages still allow is relabelling one whole signed image into a neighbouring empty slot (icon to banner, or an asset renamed without changing the sort order), a cosmetic change (R17) | `NxPackage`, `tools/nx-sign-v2.sh` |
| Trust | Official modules match one pinned fingerprint (`029233af…`). Any other valid signature installs as a **community module** after a warning ("runs code inside NexPlayer") | `ModuleLoader.OFFICIAL_FINGERPRINT`, `ModulesActivity`, `NxInstallActivity` |
| Module "permissions" | Declared in the manifest and shown to the user, but **not enforced**: module code runs in the app's process with all of its permissions and data. The ModuleKit docs and `MODULE_BOUNDARY.md` now say so plainly (contract, not a sandbox) instead of calling modules "isolated" | `HostBridge` |
| Official modules checked (14 Dec) | `vault-1.0.3.nx` (`57bc4a24…`) and `nexplayer-theme-1.0.3.nx` (`c0fe93c0…`) from the public NexPlayerModules repo: signature valid, key fingerprint `029233af…` (official), shapes pass. The ModuleKit repo holds no private keys in any commit | NexPlayerModules, NexplayerModuleDevelopmentKit |
| New exported entry | `NxInstallActivity` takes `.nx` files by VIEW (`content`/`file`, `BROWSABLE`) and SEND. It only shows the verified module; installing needs a tap, and nothing installs while the Modules tab is off | manifest |
| Launcher aliases | `LauncherDefault`/`Shuriken`/`Cloud` aliases of `MainActivity` (exported, launcher only) so themes can switch the icon | manifest, `ThemeLauncher` |
| Vault | Per-file AES-256 key wrapped by a Keystore key; AES-GCM chunks with index-bound AAD. Playback decrypts through a loopback server on `127.0.0.1`, random port, 128-bit token in the path | `modules-src/vault` |
| Vault unlock | `BiometricPrompt` with `BIOMETRIC_WEAK` and **no `CryptoObject`**: the unlock is an event, and the Keystore key isn't bound to biometric auth. A hooking tool (Frida) can fire the success callback | `HostBridge` (residual R15) |
| SMB server module | SMB2 server on port 1445, bound only to the Wi-Fi LAN address (never `0.0.0.0` or mobile data); rejects peers outside the subnet before any protocol bytes; connection cap; **read-only by default** | `modules-src/smbserver` |
| R8 | The module contract (`ModuleHost`, its nested types, `NexModule`) and host-side implementations are kept whole; otherwise modules can't link against the obfuscated APK | `proguard-rules.pro` |
| 5.1 contract additions (host 5.1.0, not in the 5.0.21 VAPT build) | `minHost` gate; per-module feature switches (host-owned state); player controls (swipes, tool buttons that may take a host button's place, player-window brightness, a brightness/volume level bar, input lock), player events, folder-listing hook and settings page. Three of these are **enforced**, unlike the older advisory permissions: `player-events`, `player-controls` and `listing` must be declared or the host ignores the module's hook. Player Controls module (`neel.nex.playercontrols`, official key): declares only `player-controls`; changes the player window's brightness, sets media volume (`STREAM_MUSIC`, no boost), and locks touch input; no network, no storage. Module-visible URIs are sanitized (SMB play URIs carry the login as userinfo; query/fragment removed). Module-supplied subtitles: regular `.srt/.ass/.ssa/.vtt/.sub` ≤ 5 MiB. A module that throws in any hook is skipped. New interfaces kept by R8 (`ContractKeepRulesTest`). **17 Dec (Phase 3.1):** the APK no longer contains an OpenSubtitles client or API-key storage (`SubtitleModuleApi/Dialog/Store` deleted; they were unreachable since 5.0.7). `playerAddSubtitle` now also requires the file to be inside the app's private files folder (canonical path). Two more additive hooks: `NexModuleTrackActions` (module rows in the subtitle panel, needs `player-controls`) and `ModuleHost.PlayerScreenEvents` (player activity on file start, needs `player-events`). Subtitles module (`neel.nex.subtitles`, official key, v2-signed): declares `player-controls` and `player-events`; talks only to `https://api.opensubtitles.com/api/v1` (HTTPS only, redirects included); stores the API key, optional password and token sealed with its own Keystore AES-GCM key (`nexplayer-subtitles-key`) in `nexplayer_subtitles.xml`, downloads in `files/subtitles/` (both excluded from backup and transfer); downloads capped at 5 MiB and 200 zip entries, zip names never used as paths; deleting the module wipes settings, downloads and the key. **18 Dec (Phase 3.3):** the APK no longer contains a GitHub client or update dialog (`UpdateChecker`, `UpdateDialog` and the `update_*` prefs deleted; a 5.0.x upgrader sees one note and the old keys are removed). Three more additive hooks: `ModuleHost.AppEvents` (app opened, no data), `setAttention` (red dot) and `installAppUpdate` (needs the new **enforced** permission `app-update`; file must be in `files/updates/`; same package and same signer as the installed app, else refused). Updates module (`neel.nex.updates`, official key, v2-signed): declares only `app-update`; talks only to `api.github.com` and the release asset host over HTTPS (every redirect hop checked); download capped at the asset size + 1 MiB and 300 MiB; state in `nexplayer_updates.xml` and the APK in `files/updates/` (both excluded from backup and transfer). `REQUEST_INSTALL_PACKAGES` stays for SMB APK install (R2 unchanged). **19 Dec (Phase 4):** Skip Intro module (`neel.nex.skipintro`, official key, v2-signed, no host change): declares `player-events` and `player-controls`; no network; stores folder URIs (host-sanitized, no login) and skip times in `nexplayer_skipintro.xml`; deleting the module wipes it. **20 Dec (host 5.2.0, versionCode 78):** four more additive hooks, two new **enforced** permissions. `item-actions`: module rows in the file ⋮ menu (local and SMB); the module receives a local path or a sanitized smb:// URI (no login, query, fragment). `media-info`: `readMediaDetails` reads a file's tracks with libVLC for a local absolute path (no `..`) or a sanitized smb:// URI of a host NexPlayer already knows; the host adds the login itself, the module never sees it; `content://`, http and anything else is refused; 10 s timeout, off the main thread. Position alarm (`player-events`) and pause/play/frame step (`player-controls`) reuse existing permissions. New contract interface `NexModuleItemActions` kept by R8 (`ContractKeepRulesTest`) | `NxPackage.checkHost`, `ModuleFeatures`, `PlayerModuleSlots`, `VerticalSwipe`, `PlayerEventHub`, `BrowserModuleFilter`, `ItemActionSlots`, `MediaDetailsReader`, `PositionAlarms`, `MODULE_BOUNDARY.md` |

MobSF scan 3 flagged the new exported activities but raised no dynamic code loading finding. Both are by design; see R15 and R16.

---

## Part B: Handoff note (for the VAPT vendor)

### B1. Builds supplied

| Build | File | Purpose | SHA-256 |
|---|---|---|---|
| Release | `nexplayer-5.0.21-universal-release.apk` | Exactly what users get: obfuscated, system CAs only | `7ba0f31802105f16c3686e64ba95c931118c81be500970db3ef477f4de8d509c` (14 Dec, 5.0.21 merge, minSdk 24, v2+v3; recompute at freeze) |
| Testing | `nexplayer-5.0.21-universal-vapt.apk` | Same code; also trusts user-installed CAs for HTTPS interception | `4008c1fd243b89b3bd965c688d912d57435855e456cff8807663d522ebce2cb6` (14 Dec, 5.0.21 merge, minSdk 24, v2+v3; recompute at freeze) |

- **Package and version:** `neel.nex.player`, 5.0.21 (versionCode 76).
- **Android support:** Android 7.0 (API 24) to Android 14 (API 34, the target). ARM devices only (arm64-v8a, armeabi-v7a).
- **Format:** universal APKs, for direct install.

### B2. Scope: features

- **Local media:** browse internal storage and USB, play video/audio (libVLC), Home (Continue watching, Favourites, Recently added).
- **SMB network shares:**
  - discovery, sign-in (saved logins), browse, stream playback
  - copy both ways (JCIFS + SMBJ), rename, move, delete
  - install APKs found on a share
- **Open with:** other apps hand a `content://` or `file://` media URI to `OpenWithActivity`.
- **Updates:** a daily GitHub release check, download, signer-verified install. 5.1: moved to the optional Updates module (`neel.nex.updates`); the app itself makes no update check and keeps only a link to the GitHub releases page.
- **Subtitle Downloader module:** OpenSubtitles search and download with the user's own API key.
- **Diagnostics:** save or share a debug log (redacted).
- **Modules (5.0.21):** install, update and remove `.nx` modules from the Modules tab or by Open-with/Share. Official modules supplied: Private Vault (biometric, encrypted files), Themes, NexPlayer theme, SMB server (share local folders on the LAN). See A7.

**Out of scope:** the GitHub and OpenSubtitles servers themselves, and the user's SMB server.

### B3. Test environment we provide

- **SMB test server:** a test SMB share or NAS (SMB2/3; SMB1 available on request) with **test credentials only**, plus sample media, subtitles and an APK. *Fill in host and credentials when shared; never production credentials.*
- **OpenSubtitles:** a test API key, or the tester's own free key.

### B4. Data flow summary

| Data | Stored where | Protection | Sent where, when |
|---|---|---|---|
| SMB passwords | `nexplayer_logins.xml` (app-private) | AES-256-GCM, key in Android Keystore; excluded from backup | Only to the SMB server it was saved for: on a user tap, or automatically only on the same network (gateway IP and MAC) it was saved on. NTLM only; plain-text passwords disabled |
| SMB usernames, server list, history, favourites, track memory | `nexplayer.xml` (app-private) | excluded from backup | not sent |
| OpenSubtitles API key, password, token | `subtitle_module.xml` (app-private); 5.1: only in the subtitles module, `nexplayer_subtitles.xml` | sealed (encrypted) values; excluded from backup | `api.opensubtitles.com` over HTTPS |
| Downloaded subtitles | app-private files dir; 5.1: `files/subtitles/` (module) | n/a | n/a |
| Thumbnails | app cache, named by hash + host tag | wiped when the host is forgotten | n/a |
| Diagnostics, debug log | app-private files dir | credentials redacted | only when the user taps Save (to Downloads) or Share |
| Update check | n/a (5.1: Updates module, `nexplayer_updates.xml`) | n/a; excluded from backup | `api.github.com` (HTTPS, no auth), once a day, only with the Updates module |

**Network:**
- HTTPS only (cleartext is blocked by the network security config).
- SMB on TCP 445 and NetBIOS 137/139 on the LAN.
- 5.3, only with the DLNA module installed, its switch on and the Network list open: SSDP on UDP 1900 (multicast 239.255.255.250) to find media servers, then HTTP to those LAN servers for folder listings and playback. All of it is libVLC's own native stack (the app's Java code makes no HTTP request, so the cleartext block is unchanged); folder links must be a private or link-local IP literal. The module stores only server names, ids (UDN) and links in `dlna_servers.xml`.
- SMB signing is set by the "Smart Sign" mode: browse and login are always signed, bulk copy uses the fast unsigned SMB 2.1 path. "Sign On" signs everything.

### B5. Exported components

| Component | Exported | Guard |
|---|---|---|
| `MainActivity` + launcher aliases `LauncherDefault`, `LauncherShuriken`, `LauncherCloud` | yes | launcher only; one alias enabled at a time |
| `OpenWithActivity` | yes | accepts `ACTION_VIEW` `content`/`file` URIs with video/audio types only; forwards only the URI, type and read grant; strips all extras |
| `NxInstallActivity` | yes | accepts `.nx` by VIEW (`content`/`file`, browsable) and SEND; verifies the signature before showing anything; installs only on a user tap and only when Modules is on |
| everything else | no | n/a |

FileProvider `neel.nex.player.fileprovider` isn't exported. Access is only through per-URI grants on intents the user starts.

### B6. Accepted residuals (known, with reasons)

Please don't report these as new findings unless you can show impact beyond what's described here.

| # | Item | Why it stays | Mitigation / user-facing warning |
|---|---|---|---|
| R1 | `MANAGE_EXTERNAL_STORAGE` (All files access) | A file manager and player for every folder, USB included, and copying anywhere | The user chooses on the Permissions screen: All files, media only (`READ_MEDIA_*`), network only, or none; All files is asked for only when picked |
| R2 | `REQUEST_INSTALL_PACKAGES` | Installing APKs found on SMB shares, and self-update | Android's own installer always confirms; updates are checked for the same package and signer. An APK of a *different* package from an SMB share installs like any sideloaded app, so a share someone else controls can offer one; the user still sees and confirms the system install screen |
| R3 | FileProvider `root-path storage/` and `external-path .` | Share any file or folder the user picks, on internal storage or USB/SD (volume names aren't known ahead) | Provider not exported; only per-URI grants from a user action |
| R4 | SMB1 available | Old routers and NAS boxes only speak SMB1 | Off by default since 3.4 ("Prefer SMB 1", noted "For old servers"); playback never retries SMB1 when it's off |
| R5 | "Smart Sign": unsigned bulk copy | Copy speed on the LAN | User can pick "Sign On"; login and browse are always signed |
| R6 | No root/emulator detection, no anti-tamper | Offline media player with no server-side account or payments; MASVS-RESILIENCE isn't in scope for this risk profile | Secrets are Keystore-backed, so a cloned app can't read saved logins |
| R7 | No certificate pinning (GitHub, OpenSubtitles) | Third-party hosts rotate certificates; pinning would break updates | HTTPS + system CAs only; the update APK is signer-verified on the device anyway |
| R8 | Task hijacking (StrandHogg): no `taskAffinity=""` | Setting it changes notification and back-stack behaviour (duplicate tasks). The OS fix landed in Android 9+ for variant 1 (see [Android guidance](https://developer.android.com/privacy-and-security/risks/strandhogg)) | Only 2 exported activities; credential screens are guarded against overlays (A2 #1) |
| R9 | Debug log can be saved to public Downloads | Support diagnostics | User action only; every credential form is redacted |
| R10 | `Log.w`/`Log.e` remain in release | Field diagnostics | Messages go through credential redaction |
| R11 | Screenshots allowed outside credential screens | It's a media player; users screenshot frames | FLAG_SECURE on credential windows only |
| R12 | minSdk 24 (Android 7), not 29 | Android 7 to 9 phones and TV boxes are still in use | Android 6 dropped and v1 signing off (14 Dec), so Janus no longer applies. MobSF's "use API 29" advice is accepted as residual |
| R13 | Weak algorithms inside jcifs (MD4, RC4, HMAC-MD5, DES) | Required by NTLM/SMB; plain-text passwords are disabled; SMB2/3 by default | n/a |
| R14 | Prebuilt native libs (libVLC, NDK libc++) lack a canary or FORTIFY in places | Upstream builds; not rebuilt by us | libVLC itself has canary, full RELRO, NX and PIE |
| R15 | Vault unlock isn't cryptographically bound to biometrics (event-only `BiometricPrompt`, `BIOMETRIC_WEAK`) | Works on devices with only Class 2 biometrics | Vault data is still AES-GCM under a Keystore key; bypass needs a rooted/instrumented device. Fix candidate: Class 3 + `CryptoObject` with an auth-bound key |
| R16 | Dynamic code loading of `.nx` modules, including community modules | The module system is a product feature | Signed packages, verified on every load, key pinned per module, private read-only storage, warning before any non-official install. Module permissions are advisory only: modules run in the app's process, which the kit docs now state |
| R17 | Official modules are still v1-signed | 5.0.21 hosts refuse the new `signature-v2.bin` entry, and the official signing key is held outside this repo | Shape checks pin every entry's byte boundaries; the remaining v1 gap is relabelling a whole signed image (icon to an empty banner slot, or an order-preserving asset rename): cosmetic. Fix: re-pack official modules with `NX_SIGN_V2=1` and `"signing": 2` once the v2-capable host ships. **15 Dec:** the signing key is back on the build machine. Vault 1.0.4 and NexPlayer Theme 1.0.4 have been re-signed (published 1.0.3 bytes unchanged, manifest adds `"signing": 2`) and are staged in `../nx-v2-staging/`. The host verifier accepts both and refuses them with `signature-v2.bin` stripped. Not published yet, because 5.0.21 hosts in the field would refuse them. SMB Server and Akatsuki can't be re-signed here: neither their artwork nor a built package is on this machine |

### B7. Contacts and reporting

- **Reporting:** map each finding to the exact build (versionCode 76, SHA-256 above). Stack traces from the obfuscated build are decoded with our private `mapping.txt`.
- **Contacts:** *fill in*.

---

### Sources

- [OWASP MASVS](https://mas.owasp.org/MASVS/), [MAS Checklist](https://mas.owasp.org/checklists/), [MASTG](https://mas.owasp.org/MASTG/)
- [OWASP Mobile Security Testing Guide (wiki)](https://wiki.owasp.org/index.php/OWASP_Mobile_Security_Testing_Guide)
- [Android: security risks catalogue](https://developer.android.com/privacy-and-security/risks)
- [Android: StrandHogg / task affinity](https://developer.android.com/privacy-and-security/risks/strandhogg)
- [HackTricks: Android task hijacking](https://desecurity.github.io/hacktricks/mobile-pentesting/android-app-pentesting/android-task-hijacking.html)
- [Strobes: OWASP MASVS testing checklist](https://strobes.co/blog/mobile-app-penetration-testing-checklist-owasp-masvs)
- [NowSecure: common mobile AppSec mistakes](https://nowsecure.com/wp-content/uploads/2024/04/NowSecureMobileAppSecMistakes.pdf)
