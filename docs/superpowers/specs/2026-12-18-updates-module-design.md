# Updates module (Phase 3.3) — design

Date: 18 Dec 2026. Branch: `feature` (5.1, unpublished). Owner: Chitrarth.

## Why

The 5.1 goal is a lighter app with less attack surface: features most
people don't need leave the APK and become optional `.nx` modules. The
in-app update checker is one of them. It talks to GitHub on its own, keeps
seven preferences, downloads an APK into the public Downloads folder and
hands it to Android's installer. Moving it out removes the GitHub client
and the update dialog (about 660 lines) from the app.

## Decisions already made (by Chitrarth, 18 Dec)

- **Phase 3.2 (APK install from SMB) stays in the app.** Most of it is SMB
  login and copy plumbing that uses the app's saved passwords and can't go
  to a module. Moving the rest would save about 200 lines for three new
  hooks. The APK icon loader stays too: its module-side part would be about
  30 lines of `PackageManager` parsing, and everything else is SMB copy and
  caching.
- **REQUEST_INSTALL_PACKAGES stays** in the manifest (SMB install needs it).
- **TV gets the same treatment as phones.** There's no TV-only update path.
  A TV with the Updates module installed gets the daily check and one-tap
  install. Without it, About shows a plain "check on GitHub" link.

## Goals

1. Delete `UpdateChecker`, `UpdateDialog`, the seven `update_*` prefs, the
   update strings and the two red dots (Settings tab, About row) from the app.
2. An official module `neel.nex.updates` that does what the app does today:
   - a daily check on the first launch of the day;
   - a manual "Check now";
   - a changelog;
   - a download with progress that survives closing the screen;
   - install only after verifying the package name and signing key.
3. The module can install **only a NexPlayer update signed with NexPlayer's
   own key**. The host enforces this, so the new permission can't be used to
   install any other app.

## Non-goals and anti-goals

- No auto-install and no silent download. Every download and install starts
  with a tap, as today.
- No change to SMB APK install, APK icons, or REQUEST_INSTALL_PACKAGES.
- No background job (WorkManager, alarms). The check still runs only when
  the app opens.
- **Anti-goal:** a host call that installs an arbitrary APK. That would turn
  any module with the permission into an app-installer. The host call is
  "install an update of this app", nothing wider.
- **Anti-goal:** the update notice getting lost. Today the dot sits on
  Settings; after the move it must still be visible from the home screen.

## Host changes (contract 5.1, additive)

1. **App-start hook.** New nested interface
   `ModuleHost.AppEvents { void onAppStart(Context app); }`.
   - Home and Main call `ModuleAppEvents.appStarted(activity)` where they
     call `UpdateChecker.maybeDailyCheck` today.
   - It runs only when Modules are on (`Prefs.modulesTabShown()`), every time
     Home or the launcher is created (review fix 18 Dec: was once per process).
     The module keeps its own once-a-day and in-flight guards.
   - It calls each loaded module that implements `AppEvents`, each wrapped
     in its own try/catch.
   - It's called on the main thread. Modules must do network work on their
     own thread; the javadoc says so.
   - No permission is needed: it carries no data.
2. **Attention dot.** `boolean setAttention(Context c, boolean on)`
   (`HostBridge`).
   - It stores the value per module id in host prefs (`module_attention_<id>`).
   - `BottomNav` shows a new red dot `navModulesDot` on the Modules tab when
     any installed, loaded module has it on. TalkBack reads "Modules, update
     available"; the wording is generic, "needs attention".
   - The module's card in the Modules list shows the same dot.
   - The value is cleared when the module is deleted (`ModuleLoader.deleteFile`).
   - A module that no longer loads doesn't count.
3. **Install own update.** `String installAppUpdate(Activity a, File apk)`
   (`HostBridge`). It returns `null` after handing the file to the system
   installer, or a plain-words reason why it didn't. The checks, in order:
   - the manifest declares the new permission **`app-update`**;
   - `apk` is inside `files/updates/` (`new File(a.getFilesDir(), "updates")`),
     using the canonical check `PlayerModuleSlots.insideDir`. This folder
     name is part of the contract (javadoc and GUIDE). *My call: a narrower
     folder than all of `filesDir` matches the FileProvider entry exactly.*
   - `SecUtil.verifyUpdateApk` passes (same package, same signer);
   - "Install unknown apps" is allowed. If not, it opens
     `ACTION_MANAGE_UNKNOWN_APP_SOURCES` and returns the reason "Allow
     NexPlayer to install updates, then tap Install again";
   - it uses `ACTION_VIEW` with a FileProvider URI on the existing
     `neel.nex.player.fileprovider` authority, with a new
     `<files-path name="updates" path="updates/"/>` entry.
4. **About row.** The Updates row behaves like this:
   - if `neel.nex.updates` is installed and loaded, tapping it opens that
     module (`ModuleRegistry.open`);
   - otherwise it shows "Check on GitHub" and opens
     `https://github.com/OverhaulxNeel/NexPlayer/releases/latest`;
   - if no browser can open it (common on TV), a dialog shows the address as
     text;
   - the value text shows the module's state only through the attention dot.
     The app keeps no update state of its own.
5. **Clean-up of old state, and a one-time note (Chitrarth, 18 Dec).**
   - On launch, if any old `update_*` key exists (meaning the user came from
     5.0.x), HomeActivity shows one dialog: "Update checks are now an
     optional module. Install Updates from the Modules tab, or check GitHub
     in About." It then removes the seven keys. Removing the keys is what
     marks the note as shown, so no new pref is needed. Fresh installs never
     see it.
   - A finished `update_download_id` download in public Downloads is left
     alone, because it belongs to the user.
6. **Contract plumbing.**
   - ProGuard keeps `ModuleHost$AppEvents`.
   - `ContractKeepRulesTest` asserts it.
   - nxpack:
     - add `app-update` to `KNOWN_PERMISSIONS` under the 5.1 group;
     - add `setAttention` and `installAppUpdate` to `HOST_51_METHODS`;
     - check whether nested `ModuleHost$AppEvents` is covered by the
       `ModuleHost` entry or needs its own entry.
   - The Kit `nexmodule-api` `ModuleHost.java` is synced.
   - GUIDE.md gets a section.
   - Modules using these need `"minHost": 77`.
7. **Removed from the app:**
   - `UpdateChecker`, `UpdateDialog`, the `Prefs` update methods,
     `navSettingsDot`, `rowUpdateDot` and the `about_update_*` strings that
     are no longer used;
   - `UpdateCheckerTest` moves to the module;
   - `SecurityGuardTest`'s UpdateDialog assertion becomes "`HostBridge.installAppUpdate`
     calls `SecUtil.verifyUpdateApk`";
   - `SecUtil.verifyUpdateApk` stays in the host.

## The module `neel.nex.updates` 1.0.0

- **Manifest:**
  - permissions `["app-update"]`;
  - features `daily-check` (default on) and `install` (default on);
  - minHost 77, signing v2, official key;
  - icon and banner drawn by `make_art.py` like the subtitles module.
- **Entry:** `UpdatesModule implements NexModule, NexModuleSettings,
  ModuleHost.AppEvents`.
- **Sources:**
  - `UpdateCheck`: the ported `UpdateChecker` logic, all pure Java and
    unit-tested:
    - `fetch(versionName)`, `compareVersions`, `cleanChangelog`,
      `safeFileName`, `formatSize`, `apkAssetScore`;
    - GitHub API `https://api.github.com/repos/OverhaulxNeel/NexPlayer/releases/latest`
      over HTTPS only;
    - asset URLs must start with `https://`, and the size comes from the
      asset.
  - `UpdateState`: the module's own prefs file `nexplayer_updates`, holding
    the day checked, tag, release URL, changelog, APK name, URL and size.
    It's not secret, so it isn't sealed.
  - `UpdateDownloader`: a single background download over HTTPS:
    - it follows redirects (GitHub sends assets through
      `objects.githubusercontent.com`) and refuses a non-HTTPS hop;
    - it writes to `files/updates/<safeName>.part` and renames to `.apk` on
      completion;
    - it's capped at the asset's size plus 1 MB and an absolute 300 MB;
    - the size must match the asset's when the asset gives one;
    - progress lives in a static holder, so reopening the screen shows it.
      It survives the screen closing but not the process being killed; a
      later tap restarts it;
    - before each new download it deletes the old `files/updates/` contents.
  - `UpdatesScreen` (`createScreen`), with these rows:
    - "Installed: X";
    - "Latest: Y", or "Up to date", or "Not checked yet";
    - a "Check now" button;
    - the changelog;
    - a Download or Install button with a progress bar;
    - "Open release page".
  - Settings view: a short how-it-works note and "Delete downloaded update".
- **Behaviour:**
  - **Daily check.** `onAppStart` with `daily-check` on runs the same
    "first launch of the day" logic as today, on a background thread with
    an in-flight guard:
    - on success: store the day; if newer, store the release and
      `setAttention(true)`, otherwise clear it and `setAttention(false)`;
    - on failure: leave the day unmarked so a later launch retries;
    - if the installed version has caught up (the user updated), clear the
      stored release and the dot even if today was already checked.
  - **Install.** When the download completes, the screen shows Install,
    which calls `host.installAppUpdate`:
    - a non-null reason is shown under the button;
    - a refused file is deleted and the button becomes "Download again";
    - if `install` is off, the screen only offers "Open release page".
  - **Remove.** `removalPrompt` says nothing is lost. Deleting the module
    deletes `files/updates/` and the prefs; the host clears the dot.
- **Strings:** English, in code, like the subtitles module.

## Packaging and docs

- **Packaging:**
  - `tools/pack-updates-nx.sh` writes to `../nx-test-kit/7-updates/updates-1.0.0.nx`.
  - It's copied to `../NexPlayerModules` with a README entry.
  - Module sources live in `modules-src/updates/`, added to the app's test
    srcDirs.
- **Backup rules:** exclude `nexplayer_updates.xml` and `updates/` (the
  downloaded APK has no place in a backup).
- **Docs:**
  - VAPT.md: the update surface moves to the module, the `app-update`
    permission is limited to self-updates, R2 is unchanged (the permission
    stays for SMB install).
  - MODULE_BOUNDARY.md.
  - MODULES_PLAN.md, which is untracked; edit it, but don't commit it.

## Testing

- **Unit tests:**
  - the ported update tests;
  - the downloader's caps and its HTTPS-only redirects (pure helpers);
  - the daily-check state machine (pure, using a clock and a fake fetch);
  - host: `installAppUpdate` refuses without `app-update`, outside
    `filesDir`, and with an APK that has the wrong package or signer
    (guard-style checks where Android APIs block a real call);
  - the attention store: set, clear, cleared on delete, and not counted when
    the module isn't loaded;
  - `AppEvents` dispatch only when Modules are on, on every app open,
    with one thrower not stopping others;
  - the keep rules and nxpack.
- **Phone test (Chitrarth, 18 Dec: test up to the installer).** The newest
  release (v5.0.4) is older than this build, so a full "installs over the
  top" test waits for the first 5.1.x release. Until then:
  - without the module: About opens the releases page and there's no dot,
    and the one-time note shows after upgrading from 5.0.x;
  - test builds get `versionName 5.0.0` through a Gradle property
    (`-PtestVersionName=5.0.0`), with no module code change and
    `versionCode` unchanged:
    - **debug-signed:** the daily check finds 5.0.4, the dot shows on the
      Modules tab and card, the download completes, and install is refused
      as signed with a different key;
    - **release-signed (official key):** verification passes and Android's
      installer opens, then refuses the downgrade. That is the expected end
      point;
  - delete the module and the dot goes.
- **TV:** install the module through the Modules tab (if the TV's document
  picker can reach the file), then repeat the check. If the TV has no
  picker, record it as a known limit; the releases-link fallback still
  works.

## Left to the builder

- Layout details of the module screen.
- The thread and handler pattern for progress.
- Exact error wording, as long as it's plain words.
- Whether the Modules list card dot reuses the existing `update_dot`
  drawable (preferred).

## Risks

- The TV document picker may not exist, which blocks installing modules on
  some TVs. This is the cost of "TV same as phone"; the fallback is the
  releases link.
- GitHub rate limits (60 requests an hour without a token) are the same as
  today.
- The download is not resumable: losing the process loses progress. That's
  acceptable for a roughly 25 MB file.
