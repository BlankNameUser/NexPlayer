package neel.nex.player.modules.subtitles;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Subtitles module core: title cleaning, safe names, zip/size caps
 *  (VAPT, moved from the app), video keys, the download index and the
 *  OpenSubtitles error messages. */
public class SubtitlesCoreTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private static final byte[] SRT =
            "1\n00:00:01,000 --> 00:00:02,000\nHi\n".getBytes(StandardCharsets.UTF_8);

    private static byte[] zip(String name, byte[] content, int extraEntries) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(bo)) {
            for (int i = 0; i < extraEntries; i++) {
                z.putNextEntry(new ZipEntry("junk" + i + ".txt"));
                z.write(1);
                z.closeEntry();
            }
            z.putNextEntry(new ZipEntry(name));
            z.write(content);
            z.closeEntry();
        }
        return bo.toByteArray();
    }

    @Test public void queryFromTitleDropsReleaseNoise() {
        assertEquals("Severance S01E01",
                SubtitleText.queryFromTitle("Severance.S01E01.1080p.WEB-DL.x265.mkv"));
    }

    @Test public void safeNameKeepsNoSeparators() {
        assertEquals("subtitle.srt", SubtitleText.safeName("subtitle"));
        assertEquals(".._x.srt", SubtitleText.safeName("../x.srt"));
        assertEquals("subtitle.srt", SubtitleText.safeName(".."));
    }

    @Test public void unzipReturnsSubtitleBytesWhateverTheEntryPath() throws Exception {
        assertArrayEquals(SRT, SubtitleText.unzipFirstSubtitle(zip("../../evil.srt", SRT, 0)));
    }

    @Test public void oversizedEntryRefused() throws Exception {
        try {
            SubtitleText.unzipFirstSubtitle(zip("a.srt", new byte[SubtitleText.MAX_BYTES + 1], 0));
            fail("oversized entry accepted");
        } catch (OpenSubtitlesClient.ApiException e) {
            assertTrue(e.getMessage().contains("too large"));
        }
    }

    @Test public void tooManyEntriesRefused() throws Exception {
        try {
            SubtitleText.unzipFirstSubtitle(zip("a.srt", SRT, SubtitleText.MAX_ZIP_ENTRIES + 1));
            fail("archive with too many entries accepted");
        } catch (OpenSubtitlesClient.ApiException e) {
            assertTrue(e.getMessage().contains("too many"));
        }
    }

    @Test public void capMatchesTheHostLimit() {
        assertEquals(5 * 1024 * 1024, SubtitleText.MAX_BYTES);
        assertEquals(200, SubtitleText.MAX_ZIP_ENTRIES);
    }

    @Test public void readCappedStopsAtLimit() throws Exception {
        assertEquals(5, SubtitleText.readCapped(new ByteArrayInputStream(new byte[5]), 5).length);
        try {
            SubtitleText.readCapped(new ByteArrayInputStream(new byte[6]), 5);
            fail("over-limit stream accepted");
        } catch (OpenSubtitlesClient.ApiException expected) { }
    }

    @Test public void movieHashOfMissingOrSmallFileIsEmpty() throws Exception {
        assertEquals("", SubtitleText.movieHash(new File(tmp.getRoot(), "nope.mkv")));
        File small = tmp.newFile("small.mkv");
        assertEquals("", SubtitleText.movieHash(small));
        assertEquals("", SubtitleText.movieHash(null));
    }

    @Test public void videoKeyIsStableHex() {
        String k = SubtitleText.videoKey("smb://host/share/a.mkv");
        assertTrue(k.matches("[0-9a-f]{64}"));
        assertEquals(k, SubtitleText.videoKey("smb://host/share/a.mkv"));
        assertFalse(k.equals(SubtitleText.videoKey("smb://host/share/b.mkv")));
    }

    @Test public void localPathOnlyForFiles() {
        assertEquals("/sdcard/a.mkv", SubtitleText.localPath("/sdcard/a.mkv"));
        assertEquals("/sdcard/a b.mkv", SubtitleText.localPath("file:///sdcard/a%20b.mkv"));
        assertNull(SubtitleText.localPath("smb://host/share/a.mkv"));
        assertNull(SubtitleText.localPath(null));
    }

    private File sub(String name) throws Exception {
        File f = new File(tmp.getRoot(), "subs/" + name);
        f.getParentFile().mkdirs();
        try (FileOutputStream o = new FileOutputStream(f)) { o.write(SRT); }
        return f;
    }

    private static SubtitleIndex.Entry entry(String key, File f) {
        SubtitleIndex.Entry e = new SubtitleIndex.Entry();
        e.videoKey = key; e.title = "A"; e.fileName = f.getName();
        e.path = f.getAbsolutePath(); e.language = "en";
        return e;
    }

    @Test public void newestDownloadIsTheChosenOne() throws Exception {
        SubtitleIndex idx = new SubtitleIndex(new File(tmp.getRoot(), "index.json"));
        File a = sub("a.srt"), b = sub("b.srt");
        idx.add(entry("K", a));
        idx.add(entry("K", b));
        assertEquals(b.getAbsolutePath(), idx.chosen("K").path);
        assertEquals(2, idx.forVideo("K").size());
        // Survives a reload from disk.
        assertEquals(b.getAbsolutePath(),
                new SubtitleIndex(new File(tmp.getRoot(), "index.json")).chosen("K").path);
    }

    @Test public void selectSwitchesTheChosenOne() throws Exception {
        SubtitleIndex idx = new SubtitleIndex(new File(tmp.getRoot(), "index.json"));
        File a = sub("a.srt"), b = sub("b.srt");
        idx.add(entry("K", a));
        idx.add(entry("K", b));
        idx.select(idx.forVideo("K").get(0));
        assertEquals(a.getAbsolutePath(), idx.chosen("K").path);
    }

    @Test public void missingFilesAreDropped() throws Exception {
        SubtitleIndex idx = new SubtitleIndex(new File(tmp.getRoot(), "index.json"));
        File a = sub("a.srt"), b = sub("b.srt");
        idx.add(entry("K", a));
        idx.add(entry("K", b));
        assertTrue(b.delete());
        assertNull(idx.chosen("K"));
        assertEquals(1, idx.all().size());
    }

    @Test public void deleteAndCleanAll() throws Exception {
        File root = new File(tmp.getRoot(), "subs");
        SubtitleIndex idx = new SubtitleIndex(new File(tmp.getRoot(), "index.json"));
        File a = sub("a.srt"), b = sub("b.srt");
        idx.add(entry("K", a));
        idx.add(entry("L", b));
        assertEquals(SRT.length * 2L, idx.totalBytes());
        assertEquals(1, idx.delete(idx.forVideo("K")));
        assertFalse(a.exists());
        assertEquals(1, idx.cleanAll(root));
        assertTrue(idx.all().isEmpty());
        assertFalse(root.exists());
    }

    @Test public void errorMessagesAreReadable() {
        assertTrue(OpenSubtitlesClient.errorFor(401, "").getMessage().contains("API key rejected"));
        assertTrue(OpenSubtitlesClient.errorFor(429, "").getMessage().contains("quota"));
        assertEquals("Bad thing",
                OpenSubtitlesClient.errorFor(500, "{\"message\":\"Bad thing\"}").getMessage());
        assertEquals("HTTP 502", OpenSubtitlesClient.errorFor(502, "").getMessage());
    }

    private static class NoKey implements OpenSubtitlesClient.Secrets {
        @Override public String apiKey() { return ""; }
        @Override public String username() { return ""; }
        @Override public String password() { return ""; }
        @Override public String token() { return ""; }
        @Override public void saveToken(String t) {}
        @Override public void clearToken() {}
    }

    @Test public void searchWithoutKeyFailsBeforeTheNetwork() throws Exception {
        try {
            new OpenSubtitlesClient(new NoKey()).search("x", "en", "");
            fail("searched without a key");
        } catch (OpenSubtitlesClient.ApiException e) {
            assertTrue(e.getMessage().contains("No API key"));
        }
    }

    private static class Creds extends NoKey {
        final String key, user, pass, token;
        Creds(String key, String user, String pass, String token) {
            this.key = key; this.user = user; this.pass = pass; this.token = token;
        }
        @Override public String apiKey() { return key; }
        @Override public String username() { return user; }
        @Override public String password() { return pass; }
        @Override public String token() { return token; }
    }

    @Test public void keyWithForeignCharactersIsAReadableError() throws Exception {
        try {
            new OpenSubtitlesClient(new Creds("abc\u00a0", "", "", "")).search("x", "en", "");
            fail("searched with a bad key");
        } catch (OpenSubtitlesClient.ApiException e) {
            assertTrue(e.getMessage(), e.getMessage().contains("API key"));
        }
        assertTrue(OpenSubtitlesClient.validKey("AbC123xyz"));
        assertFalse(OpenSubtitlesClient.validKey("abc\u00a0"));
        assertFalse(OpenSubtitlesClient.validKey("ab c"));
        assertFalse(OpenSubtitlesClient.validKey(""));
    }

    @Test public void savedLoginIsUsedBeforeTheFirstDownload() {
        assertTrue(new OpenSubtitlesClient(new Creds("k", "me", "pw", "")).shouldLoginFirst());
        assertFalse(new OpenSubtitlesClient(new Creds("k", "me", "pw", "tok")).shouldLoginFirst());
        assertFalse(new OpenSubtitlesClient(new Creds("k", "", "", "")).shouldLoginFirst());
        assertFalse(new OpenSubtitlesClient(new Creds("k", "me", "", "")).shouldLoginFirst());
    }

    @Test public void attachOnlyToTheVideoTheDialogWasFor() {
        assertTrue(SubtitleDialog.shouldAttach(false, "/a.mkv", "/a.mkv"));
        assertFalse(SubtitleDialog.shouldAttach(true, "/a.mkv", "/a.mkv"));
        assertFalse(SubtitleDialog.shouldAttach(false, "/a.mkv", "/b.mkv"));
        assertFalse(SubtitleDialog.shouldAttach(false, "/a.mkv", ""));
    }

    @Test public void currentVideoClearedWhenPlaybackStops() {
        SubtitlesModule m = new SubtitlesModule();
        m.onStart("/a.mkv", "A", 10);
        assertEquals("/a.mkv", m.currentUri());
        m.onStop(5, false);
        assertEquals("", m.currentUri());
    }
}
