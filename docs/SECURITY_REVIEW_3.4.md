# NexPlayer 3.4: security review (static code review)

Date: 10 Dec 2026 · Scope: `feature` branch with the uncommitted 3.4 changes · Method: manual source review of the manifest, resources and Java code. No dynamic testing: nothing was run on a device, no traffic was captured, no scanner (e.g. MobSF) was used, and dependency CVEs were not looked up online.

## Summary

| # | Finding | Severity | Who can exploit it |
|---|---------|----------|--------------------|
| 1 | Copy writes outside the chosen folder (path traversal via server file names) | **High** | Anyone who controls a share you copy from |
| 2 | Password can be sent in plain text; SMB1 allowed; signing not required | **Medium** | Rogue device or attacker on the same Wi-Fi |
| 3 | Saved logins are sent automatically to whatever device holds that IP | **Medium** | A device that takes over the server's IP address |
| 4 | Diagnostics reveal password length, first and last character, and can be copied to the clipboard | Low | Anyone who sees the screen or reads the clipboard |
| 5 | Verbose VLC log probably contains `smb://user:password@...` | Low | Only if the log file leaves the app (root, a debug build, sharing) |
| 6 | APK install: the staged file can be swapped before install on old Android | Low | Another app with storage permission (Android 10 and older) |
| 7 | Folder delete/copy follows directory symlinks | Low | Needs symlinks, which shared storage and USB drives normally don't have |
| 8 | Hardening gaps: cleartext traffic flag, broad permissions, no minification, minSdk 21 | Info | n/a |

## Status after the fixes (same day)

| # | Status |
|---|--------|
| 1 | **Fixed.** Server names are checked (`FolderTree.isSafeName/isSafeRel`); entries under an unsafe name are flagged and never copied; every local destination is checked to stay inside its folder (`FileCopier.isInsideLocal`). Also fixed a functional bug found while doing this: files inside subfolders of a copied folder were written to `top/a/a/file` and failed. |
| 2 | **Partly fixed.** `disablePlainTextPasswords=true`: passwords are never sent in plain text. SMB1 and optional signing are left on, because the home router's Samba only speaks SMB1; making SMB1 opt-in per server is still open. |
| 3 | **Open.** Needs the server's name or ID stored with the login and checked on connect. With #2 fixed, the remaining exposure is an NTLM response that could be cracked offline. |
| 4 | **Fixed.** Fingerprint is now length + 4 hex digits of SHA-256. |
| 5 | **Fixed.** `vlc.log` is deleted on app start and the moment verbose logging is switched off. |
| 6 | **Fixed.** APKs are staged in the private cache and always installed from that copy; the public Downloads copy is kept for the user but never installed from. |
| 7 | **Fixed.** Local walks don't follow directory symlinks; a link is listed as a plain entry, so delete removes only the link. |
| 8 | **Partly fixed.** `usesCleartextTraffic` removed. Permissions, minification, minSdk and FLAG_SECURE unchanged (product decisions). |

Tests: `CopySafetyTest` covers #1 and #4.

## Findings

### 1. Path traversal when copying from a share (High)
**Where:** `FolderTree.decodeName()` (URL-decodes server names), `VlcSmb.lastSegment()` (`Uri.decode`), `FileCopier.joinName()` (`folder + "/" + name`, no checks).

**What happens:** file names come from the SMB server and are URL-decoded. A file on the share named `..%2F..%2FDCIM%2Fx.jpg` (a perfectly legal Linux/Samba file name) decodes to `../../DCIM/x.jpg`. The `"."`/`".."` check in `walkSmbInto` only compares the whole name, so it doesn't catch this. When the folder is copied to the phone, the destination path climbs out of the folder you chose. With *All files access* (`MANAGE_EXTERNAL_STORAGE`) the app can write anywhere on shared storage. New files are created silently; an existing file is only overwritten if you answer "Overwrite" (or chose "apply to all").

**Fix:** after decoding, reject or replace any name containing `/`, `\`, NUL, or equal to `.`/`..`. Then check that the final destination's canonical path still starts with the destination folder's canonical path, as `FileDeleter.isInside()` already does for deletes. Apply this to both single-file and folder copies, and to SMB-to-SMB copies.

### 2. Plain-text passwords allowed, SMB1 allowed, signing optional (Medium)
**Where:** `SmbClient.defaultProperties()`: `disablePlainTextPasswords=false`, `minVersion=SMB1`, `signingPreferred=true` (preferred, not required). The default `prefer_smb1=true` setting also makes libVLC try SMB1 first.

**What happens:** a malicious device on the Wi-Fi, or an attacker in the middle, can pretend to be the server and ask for the password in plain text. JCIFS will send it. Because SMB1 is allowed and signing isn't enforced, the attacker can also force a downgrade to SMB1 and alter traffic.

**Fix:** set `jcifs.smb.client.disablePlainTextPasswords=true` (no legitimate modern server needs plain text). Make SMB1 opt-in per server, only after SMB2/3 fails, with a warning, instead of the global default. Consider `signingEnforced=true` for SMB2+ connections.

### 3. Saved logins follow the IP address, not the server (Medium)
**Where:** `Prefs.credsFor(host)`, used automatically in `BrowserActivity`, `FileCopier`, `FileDeleter`, `ApkInstaller`, `HomeActivity` and `SmbSetupActivity`. Discovered servers are usually saved by IP.

**What happens:** if the router hands that IP to a different device (common with DHCP), the app automatically sends the saved username and an NTLM response to it, which an attacker can crack offline. Combined with #2, it could get the password in plain text.

**Fix:** remember something that identifies the server (NetBIOS/host name, or the server GUID from SMB2 negotiate) with the login, and ask again when it doesn't match. At minimum, fixing #2 removes the plain-text path.

### 4. Password "fingerprint" in diagnostics (Low)
**Where:** `SmbClient.fingerprint()`. It writes `len=N first='a' last='z'` into the diagnostics, which are shown on screen and can be copied to the clipboard (`BrowserActivity`, `SmbSetupActivity`).

**What happens:** this reveals 2 characters and the length of the password. Before Android 10, any app can read the clipboard.

**Fix:** show only the length, or a short hash (e.g. the first 4 hex characters of SHA-256), which still proves the password wasn't changed on the way.

### 5. Verbose VLC log probably holds credentials (Low)
**Where:** `PlayerActivity`: with *Verbose logs* on, libVLC writes to `cache/vlc.log`. Play URIs embed `user:password@` (`SmbClient.playUri`), and VLC logs the locations it opens.

**What happens:** the file is app-private, so the risk is limited to rooted phones, debug builds (`run-as`), or the user sharing the log for support.

**Fix:** delete `vlc.log` when verbose logging is switched off and on app start. Or pass credentials through the `--smb-user`/`--smb-pwd` options (already used elsewhere) instead of in the URI.

### 6. APK staged in app external storage before install (Low)
**Where:** `ApkInstaller` stages to `getExternalFilesDir(DOWNLOADS)/apk-install/`.

**What happens:** on Android 10 and older, other apps with storage permission can write there and could swap the APK between download and install. Android still shows the package name and refuses to update an app signed with a different key, so the damage is limited to installing a different *new* app.

**Fix:** stage in `getCacheDir()` (truly private; already the fallback), or use `PackageInstaller` sessions, which stream the APK straight to the system.

### 7. Recursive walks follow directory symlinks (Low)
**Where:** `FolderTree.walkLocalInto()` (`File.isDirectory()` follows links). There is no loop guard.

**What happens:** deleting or copying a folder that contains a symlink to another folder would act on the target. A symlink loop recurses until the app crashes. Shared storage (FUSE) and FAT/exFAT USB drives normally can't contain symlinks, so this is mostly theoretical.

**Fix:** skip entries whose canonical path is outside the root being walked (or use `Files.isSymbolicLink`, API 26+).

### 8. Hardening (Info)
- `android:usesCleartextTraffic="true"`: the app makes no HTTP requests, so it can be removed (or replaced with a network security config).
- `MANAGE_EXTERNAL_STORAGE` and `REQUEST_INSTALL_PACKAGES` are powerful permissions. They're needed for the features, but Google Play restricts both. They also raise the impact of #1.
- `minifyEnabled false` in release: no code shrinking or obfuscation. Low value for an open project; keep it off unless libVLC keep rules are added.
- `minSdk 21`: on Android 5.x, saved passwords cannot be Keystore-encrypted (still excluded from backup), and older task-hijacking protections are missing. Consider minSdk 23.
- No `FLAG_SECURE` on the sign-in screens, so passwords shown with "Show password" can appear in screenshots and the recent-apps preview. Optional.
- Third-party code: libVLC parses untrusted media from network shares, so it is the largest attack surface in the app. Keep `libvlc-all` and `jcifs-ng` on their latest releases and watch VideoLAN security advisories.

## Checked and fine
- **Exposed components:** only the launcher activity is exported, and it reads no intent data. All other activities, the service and the FileProvider are private.
- **FileProvider:** only the two `apk-install` folders are shared, nothing else.
- **PendingIntents** use `FLAG_IMMUTABLE`.
- **No passwords in logcat;** the diagnostics file in Downloads uses credential-stripped URIs.
- **History keys and media-session metadata** never contain credentials (the lock screen shows only the title).
- **Saved logins (3.4):** AES-GCM with a Keystore key, stored in their own file excluded from cloud backup and device transfer. The old plain-text copy is deleted after migration.
- **Password fields** are masked; JSON parsing of stored data fails safely.
- **Release signing secrets** are kept outside the repo and ignored by git.

## Suggested order
1. Fix #1 (path traversal): small, self-contained, highest impact.
2. Fix #2 (one-line `disablePlainTextPasswords=true`, then SMB1 opt-in).
3. #4 and #5 (quick).
4. #3, #6, #7 and the hardening items when convenient.
5. Before a public release: a dynamic test (MobSF scan of the release APK, plus traffic capture against a test Samba server).
