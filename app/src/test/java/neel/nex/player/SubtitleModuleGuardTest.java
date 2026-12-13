package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Guard: Subtitle Downloader module stays private-storage,
 *  user-key, toggle-off-removes-effects, player button gated. */
public class SubtitleModuleGuardTest {

    private static String read(String rel) throws Exception {
        String[] candidates = {rel, "app/" + rel, "../app/" + rel};
        for (String c : candidates) {
            File f = new File(c);
            if (f.isFile()) return new String(Files.readAllBytes(f.toPath()),
                    StandardCharsets.UTF_8);
        }
        fail("cannot locate " + rel);
        return "";
    }

    @Test public void privateStoragePathCentric() throws Exception {
        String store = read("src/main/java/neel/nex/player/SubtitleModuleStore.java");
        assertTrue(store.contains("getFilesDir()"));
        assertTrue(store.contains("\"subtitle_module\""));
        assertTrue(store.contains("stripCredentials"));
        assertTrue(store.contains("SecretStore.seal"));
        assertTrue(store.contains("onModulesDisabled"));
    }

    @Test public void openSubtitlesFlowUserKey() throws Exception {
        String api = read("src/main/java/neel/nex/player/SubtitleModuleApi.java");
        assertTrue(api.contains("api.opensubtitles.com/api/v1"));
        assertTrue(api.contains("moviehash="));
        assertTrue(api.contains("/download"));
        assertTrue(api.contains("\"Api-Key\""));
        String dialog = read("src/main/java/neel/nex/player/SubtitleModuleDialog.java");
        assertTrue(dialog.contains("API consumers"));
        assertTrue(dialog.contains("Clean all"));
        assertTrue(dialog.contains("Delete selected"));
    }

    @Test public void playerButtonGatedAndAutoSelect() throws Exception {
        String player = read("src/main/java/neel/nex/player/PlayerActivity.java");
        assertTrue(player.contains("btnDownloadSubtitles"));
        assertTrue(player.contains("prefs.modulesTabShown() ? View.VISIBLE : View.GONE"));
        String ret = read("src/main/java/neel/nex/player/PlayerReturnChunk.java");
        assertTrue(ret.contains("attachModuleSubtitles"));
        assertTrue(ret.contains("addSlave(IMedia.Slave.Type.Subtitle"));
        String settings = read("src/main/java/neel/nex/player/SettingsActivity.java");
        assertTrue(settings.contains("SubtitleModuleStore.onModulesDisabled"));
    }

    @Test public void queryCleaning() {
        assertEquals("Severance S01E01",
                SubtitleModuleApi.queryFromTitle("Severance.S01E01.1080p.WEB-DL.x265.mkv"));
        assertEquals("subtitle.srt", SubtitleModuleApi.safeName("subtitle"));
    }
}
