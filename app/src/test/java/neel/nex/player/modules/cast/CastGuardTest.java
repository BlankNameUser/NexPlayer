package neel.nex.player.modules.cast;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Locale;

import org.junit.Test;

/** Cast guards (host 5.4.13 + cast 2.4.0): ALL Cast code
 *  is host-side; the .nx is a thin enabler (one entry
 *  class, contract-only imports, no discovery/UI/state/
 *  playback logic, icon inside the package). Gating:
 *  Home icon beside Refresh + Displays + routing only
 *  while the enabler is installed and its cast-home
 *  feature is on, dormant otherwise. Crash-fix invariants:
 *  browse/DLNA LibVLC release sequenced before cast
 *  discovery/load with load-window exclusivity, cast
 *  start bypasses the landscape wait, local surface
 *  callbacks disarmed/guarded in cast mode, local start
 *  sequences after the cast player release. Pack manifest
 *  2.4.0 / code 25 / minHost 96, official v2. R8 keeps
 *  every contract interface. Banned tokens are built by
 *  concatenation so this file does not itself contain
 *  them. */
public class CastGuardTest {
    private static final String BANNED_ENGINE = "goo" + "gle";
    private static final String BANNED_TYPE = "octet" + "-stream";

    static File srcDir() {
        String base = "modules-src/cast/java/neel/nex/player/modules/cast/";
        File dir = new File(base);
        if (!dir.isDirectory()) dir = new File("../" + base);
        assertTrue("cast source dir", dir.isDirectory());
        return dir;
    }

    static File repoFile(String rel) {
        File f = new File(rel);
        return f.exists() ? f : new File("../" + rel);
    }

    static String read(File f) throws Exception {
        return new String(Files.readAllBytes(f.toPath()),
                StandardCharsets.UTF_8);
    }

    static String host(String name) throws Exception {
        return read(repoFile(
                "app/src/main/java/neel/nex/player/" + name));
    }

    private static int count(String s, String needle) {
        int n = 0, i = 0;
        while ((i = s.indexOf(needle, i)) >= 0) {
            n++;
            i += needle.length();
        }
        return n;
    }

    @Test public void moduleIsThinEnablerOnly() throws Exception {
        File[] fs = srcDir().listFiles(
                (d, n) -> n.endsWith(".java"));
        assertTrue(fs != null);
        assertEquals("exactly one module source file",
                1, fs.length);
        assertEquals("CastModule.java", fs[0].getName());
        // The moved UI/discovery files must not exist
        // module-side any more (no logic duplication).
        for (String gone : new String[]{"CastDialogs.java",
                "CastScreen.java", "CastRemote.java",
                "CastStateSync.java", "CastUi.java",
                "CastLog.java", "CastUtil.java",
                "CastCrypto.java", "CastClient.java",
                "CastServer.java", "CastCasting.java",
                "CastSmbSource.java", "CastRequest.java"}) {
            assertFalse(gone + " must be host-side/deleted",
                    new File(srcDir(), gone).exists());
        }
        String mod = read(fs[0]);
        assertTrue(mod.split("\n", -1).length < 160);
        for (String line : mod.split("\n")) {
            if (line.startsWith("import neel.nex.player."))
                assertTrue(line, line.startsWith(
                        "import neel.nex.player.modules.host."));
        }
        for (String want : new String[]{
                "NexModuleHomeActions", "homeActions",
                "\"cast\"", "\"Cast to TV\"", "\"cast.png\"",
                "\"cast-home\"", "removalPrompt", "castStop"}) {
            assertTrue("thin module missing " + want,
                    mod.contains(want));
        }
        // No logic: no discovery/UI/state/playback surface.
        for (String bad : new String[]{"castStartDiscovery",
                "castConnect", "castLoad", "castPlay",
                "castPause", "castSeek", "castSetVolume",
                "CastListener", "AlertDialog", "SeekBar",
                "TextView", "Toast", "Handler",
                "android.util.Log", "Log.d(", "System.out",
                "printStackTrace", BANNED_TYPE}) {
            assertFalse("thin module must not contain " + bad,
                    mod.contains(bad));
        }
        assertFalse(mod.toLowerCase(Locale.ROOT)
                .contains(BANNED_ENGINE));
    }

    @Test public void hostOwnsAllCastUi() throws Exception {
        for (String name : new String[]{"CastHostState.java",
                "CastDialogs.java", "CastScreen.java",
                "CastRemote.java", "CastStateSync.java",
                "CastUi.java", "CastLog.java", "CastUtil.java",
                "CastLibVlcGate.java", "CastBridge.java",
                "CastVlcEngine.java", "PlayerCastMode.java"}) {
            String s = host(name);
            assertTrue(name + " host package",
                    s.startsWith("package neel.nex.player;"));
            assertTrue(name + " chunk limit",
                    s.split("\n", -1).length < 599
                            || name.equals("CastVlcEngine.java"));
            // Moved UI files must not name another engine;
            // bridge/engine comments legitimately say
            // "No <that> SDK" about the route not taken.
            if (!name.equals("CastBridge.java")
                    && !name.equals("CastVlcEngine.java")
                    && !name.equals("PlayerCastMode.java"))
                assertFalse(name + " other-engine token",
                        s.toLowerCase(Locale.ROOT)
                                .contains(BANNED_ENGINE));
            assertFalse(name + " media-type token",
                    s.contains(BANNED_TYPE));
        }
        String dialogs = host("CastDialogs.java");
        assertEquals(1, count(dialogs, "\"Displays\""));
        assertEquals(1, count(dialogs, "\"DISCONNECT\""));
        assertEquals(0, count(dialogs, "\"Stop\""));
        assertTrue(dialogs.contains("displaysDialog.isShowing()"));
        assertTrue(dialogs.contains("clearUiListener(fill)"));
        assertTrue(dialogs.indexOf("setBackgroundDrawable")
                < dialogs.indexOf("dialog.show()"));
        String screen = host("CastScreen.java");
        assertEquals(1, count(screen, "\"Stop\""));
        for (String want : new String[]{"Chromecast built-in",
                "same Wi-Fi", "DRM", "Vault", ".vtt",
                "cast icon in any header", "Displays",
                "Long-press diagnostics to copy", "hairline"}) {
            assertTrue("guide missing " + want,
                    screen.contains(want));
        }
        String state = host("CastHostState.java");
        for (String want : new String[]{"enabledEnabler",
                "installedEnabler", "openDisplays",
                "moduleRemoved", "castStartDiscovery",
                "castConnect", "Connected to renderer '",
                "Disconnected from renderer '",
                "engine=vlc-renderer", "copyDiagnostics"}) {
            assertTrue("host state missing " + want,
                    state.contains(want));
        }
        assertTrue(host("CastLog.java")
                .contains("engine=vlc-renderer"));
        assertTrue(host("CastStateSync.java")
                .contains("\"volume sent=\""));
    }

    @Test public void gatingWiring() throws Exception {
        // Home slot beside Refresh, feature-gated by pick(),
        // cast action host-dispatched, icon from the .nx.
        String slots = host("HomeModuleSlots.java");
        assertTrue(slots.contains("\"home-actions\""));
        assertTrue(slots.contains("isCastEnabler"));
        assertTrue(slots.contains("CastHostState.openDisplays"));
        assertFalse(slots.contains("neel.nex.cast"));
        String home = host("HomeActivity.java");
        assertTrue(home.contains("HomeModuleSlots.refresh"));
        String layout = read(repoFile(
                "app/src/main/res/layout/activity_home.xml"));
        int refreshAt = layout.indexOf("btnHomeRefresh");
        int slotAt = layout.indexOf("btnHomeModuleAction");
        int searchAt = layout.indexOf("btnHomeSearch");
        assertTrue("slot beside refresh",
                refreshAt < slotAt && slotAt < searchAt);
        // Displays + routing dormant without enabler/feature.
        String state = host("CastHostState.java");
        assertTrue(state.contains("ModuleFeatureStore.enabled"));
        assertTrue(state.contains("if (!isEnabled(app)) return"));
        String playerMode = host("PlayerCastMode.java");
        assertTrue(playerMode.contains(
                "CastHostState.enabledEnabler"));
        assertTrue(playerMode.contains("shouldRoute"));
        assertTrue(playerMode.contains("Playing on "));
        assertFalse(playerMode.contains("neel.nex.cast"));
        // Host renders the Cast page; removal stops cast.
        String screenAct = host("ModuleScreenActivity.java");
        assertTrue(screenAct.contains("CastHostState.isEnabler"));
        assertTrue(screenAct.contains("CastHostState.createScreen"));
        String modules = host("ModulesActivity.java");
        assertTrue(modules.contains("CastHostState.moduleRemoved"));
        // Feature off stops the session (dormant at once).
        assertTrue(state.contains("registerFeatureEvents"));
        assertTrue(state.contains("stopDiscovery()"));
    }

    @Test public void crashFixInvariants() throws Exception {
        // Overlap gate: browse/DLNA instances released
        // before cast discovery + load, exclusivity during
        // the load window, cleared at window end.
        String gate = host("CastLibVlcGate.java");
        for (String want : new String[]{
                "releaseOthersForDiscovery",
                "releaseOthersForLoad", "clearExclusive",
                "VlcSmb.releaseBrowseLibForCast",
                "LanMedia.releaseLibForCast"}) {
            assertTrue("gate missing " + want,
                    gate.contains(want));
        }
        String engine = host("CastVlcEngine.java");
        // 5.4.14 shared singleton: no gate releases.
        assertTrue(engine.contains("SharedLibVlc.get(ctx)"));
        assertTrue(engine.contains("shared-libvlc"));
        assertFalse(engine.contains("releaseOthersForLoad()"));
        String smb = host("VlcSmbStateChunk.java");
        assertTrue(smb.contains("releaseBrowseLibForCast"));
        assertTrue(smb.contains("castExclusive"));
        assertTrue(smb.contains("browseLib.release()"));
        String lan = host("LanMedia.java");
        assertTrue(lan.contains("releaseLibForCast"));
        assertTrue(lan.contains("listsInFlight"));
        // Landscape bypass for cast start.
        String layout = host("PlayerLayoutChunk.java");
        int bypass = layout.indexOf(
                "cast start bypasses the landscape wait");
        assertTrue(bypass >= 0);
        assertTrue(layout.indexOf("PlayerCastMode.shouldRoute",
                bypass) < layout.indexOf(
                "boolean landscapeRequired", bypass));
        // Surface callbacks disarmed + guarded in cast mode.
        String start = host("PlayerStartChunk.java");
        assertTrue(start.contains("removeCallback(surfaceCallback)"));
        assertTrue(start.contains("observedSurface = null"));
        String stateChunk = host("PlayerStateChunk.java");
        assertTrue(count(stateChunk,
                "if (castMode != null) return;") >= 2);
        String ret = host("PlayerReturnChunk.java");
        assertTrue(ret.contains(
                "if (castMode != null) return; // 5.4.13"));
        assertTrue(ret.contains("castMode != null || player == null"));
        String life = host("PlayerLifecycleChunk.java");
        assertTrue(life.contains(
                "if (castMode == null) observeVideoSurface()"));
        // Local start sequences after cast player release.
        assertTrue(start.contains("CastBridge.pendingReleaseToken()"));
        assertTrue(start.contains("cast-release-wait"));
        assertTrue(engine.contains("releaseToken()"));
        assertTrue(engine.contains("awaitRelease"));
        String bridge = host("CastBridge.java");
        assertTrue(bridge.contains("pendingReleaseToken"));
        // 5.4.12 sequencing invariants still hold.
        for (String want : new String[]{"rendererNeedsApply",
                "appliedRendererId", "loadedMedia",
                "hasUserinfo(p.url)", "cast-stage.log",
                "mine.getMedia()", "ready.parse()",
                "item.retain()", "selected.release()",
                "setVideoTitleDisplay"}) {
            assertTrue("engine missing " + want,
                    engine.contains(want));
        }
        assertFalse(engine.contains("player.getVolume()"));
        String release = engine.substring(
                engine.indexOf("private void releasePlayer()"));
        assertFalse(release.contains("mine.stop()"));
        assertTrue(start.contains("cast-local-teardown"));
        assertTrue(start.contains("mode.beginLoad(resumeMs)"));
    }

    @Test public void packScriptManifest() throws Exception {
        String sh = read(repoFile("tools/pack-cast-nx.sh"));
        for (String want : new String[]{
                "\"id\": \"neel.nex.cast\"",
                "\"name\": \"Cast\"",
                "\"version\": \"3.0.2\"",
                "\"versionCode\": 35",
                "\"minHost\": 107", "\"signing\": 2",
                "\"permissions\": [\"cast\", \"home-actions\"]",
                "{\"id\": \"cast-home\", \"name\": \"Cast icon in headers\", \"default\": true}",
                "neel.nex.player.modules.cast.CastModule",
                "--v2", "12-cast", "cast-3.0.2.nx",
                "Chromecast", "make_art.py",
                "THIN ENABLER"}) {
            assertTrue("pack script missing " + want,
                    sh.contains(want));
        }
        assertFalse(sh.contains("\"accent\""));
        assertFalse(sh.contains("cast-2.3.5.nx"));
        assertFalse(sh.toLowerCase(Locale.ROOT)
                .contains(BANNED_ENGINE));
        String art = read(repoFile(
                "modules-src/cast/make_art.py"));
        assertTrue(art.contains("assets"));
        assertTrue(art.contains("cast.png"));
        assertFalse(art.contains("cast-filled.png"));
        assertTrue(art.contains("icon.png"));
    }

    @Test public void versionAndR8Keeps() throws Exception {
        String gradle = read(repoFile("app/build.gradle"));
        assertTrue(gradle.contains("versionCode 109"));
        assertTrue(gradle.contains("'6.0.4'"));
        String proguard = read(repoFile("app/proguard-rules.pro"));
        for (String iface : new String[]{"ModuleHost",
                "NexModule", "NexModulePlayerControls",
                "NexModuleBrowser", "NexModuleSettings",
                "NexModuleTrackActions",
                "NexModuleItemActions",
                "NexModuleMediaInfo",
                "NexModuleNetworkSource",
                "NexModuleHomeActions"}) {
            assertTrue("proguard keep missing " + iface,
                    proguard.contains(
                            "neel.nex.player.modules.host."
                            + iface + " { *; }"));
        }
        assertTrue(proguard.contains(
                "NexModuleHomeActions$* { *; }"));
        assertTrue(proguard.contains("ModuleHost$* { *; }"));
        // VAPT (Chitrarthrai) kept + verified in 6.0.0:
        // minify/shrink on, debuggable off, v1 signing off
        // (Janus), log stripping, no backup/cleartext.
        for (String want : new String[]{"minifyEnabled true",
                "shrinkResources true", "debuggable false",
                "enableV1Signing false", "enableV2Signing true",
                "enableV3Signing true", "minSdk 24"}) {
            assertTrue("VAPT gradle missing " + want,
                    gradle.contains(want));
        }
        assertTrue(proguard.contains("assumenosideeffects"));
        String manifest = read(repoFile(
                "app/src/main/AndroidManifest.xml"));
        assertTrue(manifest.contains(
                "android:allowBackup=\"false\""));
        assertTrue(manifest.contains(
                "android:usesCleartextTraffic=\"false\""));
        // 6.0.0 instant animated play/pause + 8s black.
        String mode = host("PlayerCastMode.java");
        assertTrue(mode.contains("DIM_AFTER_MS = 8000L"));
        String ui = host("PlayerCastUi.java");
        assertTrue(ui.contains("ACTION_DOWN"));
        assertTrue(ui.contains("setImageAlpha"));
        // 6.0.2 live icon sync: engine snapshot is the
        // single source of truth on both surfaces; no
        // optimistic stage may swallow a snapshot, nested
        // snapshots queue instead of dropping, and the
        // service re-registers + publishes the loaded
        // snapshot after commands.
        assertFalse(mode.contains("optimisticStage ="));
        assertTrue(mode.contains("CastLiveState.Renderer"));
        assertTrue(mode.contains("renderSnapshot"));
        assertTrue(mode.contains("queuedState"));
        assertTrue(mode.contains("void resync()"));
        String live = host("CastLiveState.java");
        assertTrue(live.contains("class Renderer"));
        String latch = host("CastIntentLatch.java");
        assertTrue(latch.contains("ignorePlayingEvent"));
        assertTrue(latch.contains("ignorePausedEvent"));
        String engine = host("CastVlcEngine.java");
        assertTrue(engine.contains("intentLatch.command"));
        assertTrue(engine.contains("deliverSnapshot"));
        assertTrue(engine.contains("broadcastState(true)"));
        String svc = host("CastPlaybackService.java");
        assertTrue(svc.contains("publishSnapshot()"));
        assertTrue(svc.contains("CastLiveState.playing"));
        assertTrue(ui.contains("removeAllListeners"));
    }
    @Test public void stabilityRound5417() throws Exception {
        // Portrait cast screen, no volume UI anywhere, idle
        // black, audio picker + honest subtitles.
        String mode = host("PlayerCastMode.java");
        assertTrue(mode.contains("SCREEN_ORIENTATION_PORTRAIT"));
        assertTrue(mode.contains("remaining("));
        assertTrue(mode.contains("DIM_AFTER_MS"));
        assertTrue(mode.contains("audioTracks"));
        assertTrue(mode.contains(
                "Subtitles not yet supported while casting"));
        assertFalse(mode.contains("setVolume"));
        assertFalse(mode.contains("Cast volume"));
        String ui = host("PlayerCastUi.java");
        assertTrue(ui.contains("ic_cast_outline"));
        assertFalse(ui.contains("ic_cast_filled"));
        assertFalse(ui.contains("Cast volume"));
        String screen = host("CastScreen.java");
        assertFalse(screen.contains("volSeek"));
        assertFalse(screen.contains("Cast volume"));
        // Media notification service: session + style +
        // seek + output, mediaPlayback foreground type.
        String svc = host("CastPlaybackService.java");
        for (String want : new String[]{"MediaSessionCompat",
                "MediaStyle", "ACTION_SEEK_TO",
                "FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK",
                "CastDisplaysActivity", "savePosition"}) {
            assertTrue("service missing " + want,
                    svc.contains(want));
        }
        String manifest = read(repoFile(
                "app/src/main/AndroidManifest.xml"));
        assertTrue(manifest.contains("CastPlaybackService"));
        assertTrue(manifest.contains(
                "foregroundServiceType=\"mediaPlayback\""));
        // Cast icon every header + player, filled/outline.
        String header = host("CastHeader.java");
        assertFalse(header.contains("cast-filled.png"));
        assertTrue(header.contains("cast.png"));
        assertTrue(header.contains("enabledEnabler"));
        for (String layout : new String[]{
                "activity_browser.xml", "activity_modules.xml",
                "activity_settings.xml", "activity_player.xml"}) {
            String xml = read(repoFile(
                    "app/src/main/res/layout/" + layout));
            assertTrue(layout + " cast icon",
                    xml.contains("btnCast"));
        }
        // Send to TV in the file menu, pending-after-connect.
        String menu = host("ItemMenu.java");
        assertTrue(menu.contains("Send to TV"));
        assertTrue(menu.contains("sendToTv"));
        String state = host("CastHostState.java");
        assertTrue(state.contains("pendingAfterConnect"));
        // Rejected ideas stay rejected.
        for (String name : new String[]{"PlayerCastMode.java",
                "CastPlaybackService.java",
                "CastStateSync.java"}) {
            String src = host(name).toLowerCase(Locale.ROOT);
            assertFalse(name + " auto-next",
                    src.contains("auto-next")
                            && !src.contains("no auto-next"));
            assertFalse(name + " auto-reconnect",
                    src.contains("autoreconnect"));
        }
    }

}