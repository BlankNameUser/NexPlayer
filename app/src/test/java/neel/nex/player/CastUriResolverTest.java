package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.content.ContextWrapper;

import org.junit.Test;

/** §6 resolver scheme table + §11 error taxonomy/redaction.
 *  5.4.8: content resolves to a real path or a named cache
 *  copy, never an fd (TV showed "fd://118" blank). */
public class CastUriResolverTest {
    @Test public void classifySchemeTable() {
        assertEquals(CastUriResolver.Kind.CONTENT,
                CastUriResolver.classify("content://media/1"));
        assertEquals(CastUriResolver.Kind.FILE_PATH,
                CastUriResolver.classify("file:///sdcard/m.mp4"));
        assertEquals(CastUriResolver.Kind.FILE_PATH,
                CastUriResolver.classify("/sdcard/m.mp4"));
        assertEquals(CastUriResolver.Kind.NETWORK,
                CastUriResolver.classify("smb://h/s/m.mp4"));
        assertEquals(CastUriResolver.Kind.NETWORK,
                CastUriResolver.classify("http://h/m.mp4"));
        assertEquals(CastUriResolver.Kind.NETWORK,
                CastUriResolver.classify("https://h/m.mp4"));
        assertEquals(CastUriResolver.Kind.NETWORK,
                CastUriResolver.classify("ftp://h/m.mp4"));
        assertEquals(CastUriResolver.Kind.UNSUPPORTED,
                CastUriResolver.classify("javascript:alert(1)"));
        assertEquals(CastUriResolver.Kind.UNSUPPORTED,
                CastUriResolver.classify(""));
        assertEquals(CastUriResolver.Kind.UNSUPPORTED,
                CastUriResolver.classify(null));
    }

    @Test public void filePathDecoding() {
        assertEquals("/sdcard/a b.mp4",
                CastUriResolver.filePathOf(
                        "file:///sdcard/a%20b.mp4"));
        assertEquals("/sdcard/m.mp4",
                CastUriResolver.filePathOf("file:/sdcard/m.mp4"));
        assertEquals("/sdcard/m.mp4",
                CastUriResolver.filePathOf(
                        "file://localhost/sdcard/m.mp4"));
        assertNull(CastUriResolver.filePathOf(
                "file://otherhost/sdcard/m.mp4"));
        assertEquals("/sdcard/m.mp4",
                CastUriResolver.filePathOf("/sdcard/m.mp4"));
        assertNull(CastUriResolver.filePathOf("smb://h/s/m.mp4"));
    }

    @Test public void unsupportedAndUnreadableNamed() {
        try {
            CastUriResolver.resolve(new ContextWrapper(null),
                    "javascript:alert(1)");
            fail("expected CastError");
        } catch (CastError e) {
            assertEquals(CastError.Code.E_URI_UNSUPPORTED, e.code);
            assertEquals("resolve", e.stage());
            assertTrue(e.userText().contains("javascript"));
        }
        try {
            CastUriResolver.resolve(new ContextWrapper(null),
                    "file:///definitely/not/here.mp4");
            fail("expected CastError");
        } catch (CastError e) {
            assertEquals(CastError.Code.E_URI_UNREADABLE, e.code);
        }
    }

    @Test public void networkPassesThroughSmbNameSwapped() {
        try {
            CastUriResolver.Resolved http = CastUriResolver
                    .resolve(new ContextWrapper(null),
                            "http://192.168.1.2/v.mp4");
            assertEquals("http://192.168.1.2/v.mp4",
                    http.libVlcUri);
            assertEquals("http", http.scheme);
            // SMB userinfo (saved login) is kept for libVLC.
            CastUriResolver.Resolved smb = CastUriResolver
                    .resolve(new ContextWrapper(null),
                            "smb://user:pass@192.168.1.1/s/m.mkv");
            assertEquals("smb://user:pass@192.168.1.1/s/m.mkv",
                    smb.libVlcUri);
        } catch (CastError e) {
            fail(e.getMessage());
        }
    }

    @Test public void redactionNeverLeaksCredentials() {
        assertEquals("smb://192.168.1.1/s/m.mkv",
                CastError.redact(
                        "smb://user:s3cret@192.168.1.1/s/m.mkv"));
        assertFalse(CastError.redact(
                "smb://user:s3cret@h/s/m.mkv").contains("s3cret"));
        assertEquals("http://h/v.mp4",
                CastError.redact("http://h/v.mp4"));
        assertEquals("", CastError.redact(null));
    }

    @Test public void encounteredErrorStageMapping() {
        CastError load = CastError.encountered(false, "content");
        assertEquals(CastError.Code.E_LOAD, load.code);
        assertEquals("load", load.stage());
        assertTrue(load.userText().contains("content"));
        CastError playback = CastError.encountered(true, "smb");
        assertEquals(CastError.Code.E_PLAYBACK, playback.code);
        assertEquals("playback", playback.stage());
        // No bare numeric codes in user wording.
        assertFalse(load.userText().contains("code 3"));
    }

    @Test public void schemeOf() {
        assertEquals("content",
                CastError.schemeOf("content://media/1"));
        assertEquals("smb", CastError.schemeOf("SMB://h/s"));
        assertEquals("", CastError.schemeOf("/sdcard/m.mp4"));
        assertEquals("", CastError.schemeOf(null));
    }

    @Test public void documentPathShapes() {
        assertEquals("/storage/emulated/0/Movies/a.mp4",
                CastUriResolver.documentPath(
                        "com.android.externalstorage.documents",
                        "primary:Movies/a.mp4"));
        assertEquals("/storage/1234-ABCD/Movies/a.mp4",
                CastUriResolver.documentPath(
                        "com.android.externalstorage.documents",
                        "1234-ABCD:Movies/a.mp4"));
        assertEquals("/storage/emulated/0/Download/a.mp4",
                CastUriResolver.documentPath(
                        "com.android.providers.downloads.documents",
                        "raw:/storage/emulated/0/Download/a.mp4"));
        // Ids without a path: DATA query / cache copy decide.
        assertNull(CastUriResolver.documentPath(
                "com.android.providers.media.documents",
                "video:123"));
        assertNull(CastUriResolver.documentPath(
                "com.android.providers.downloads.documents",
                "msf:123"));
        assertNull(CastUriResolver.documentPath(null, "primary:x"));
        assertNull(CastUriResolver.documentPath(
                "com.android.externalstorage.documents", null));
    }

    @Test public void cacheFileNameKeepsRealNameAndExtension() {
        assertEquals("Screen recording.mp4",
                CastUriResolver.cacheFileName(
                        "Screen recording.mp4", "video/mp4", ""));
        // Path pieces and control chars never survive.
        assertEquals("a_b.mkv", CastUriResolver.cacheFileName(
                "/x/y/a\nb.mkv", null, ""));
        assertEquals("hidden.mp4", CastUriResolver.cacheFileName(
                ".hidden.mp4", null, ""));
        // No extension in the name: MIME supplies it, so the
        // sout chain can name the stream for the receiver.
        assertEquals("clip.mp4", CastUriResolver.cacheFileName(
                "clip", "video/mp4", ""));
        assertEquals("movie.mkv", CastUriResolver.cacheFileName(
                "movie", "video/x-matroska", ""));
        assertEquals("subs.vtt", CastUriResolver.cacheFileName(
                "subs", "text/vtt", ""));
        // Title hint, then a plain fallback.
        assertEquals("My Title.mp4", CastUriResolver.cacheFileName(
                "", "video/mp4", "My Title"));
        assertEquals("cast", CastUriResolver.cacheFileName(
                null, null, null));
    }

    @Test public void cacheCopyCloseDeletesOnlyTheCopy()
            throws Exception {
        java.io.File dir = java.nio.file.Files
                .createTempDirectory("cast-test").toFile();
        java.io.File copy = new java.io.File(dir, "a.mp4");
        assertTrue(copy.createNewFile());
        CastUriResolver.Resolved r = new CastUriResolver.Resolved(
                copy.getAbsolutePath(), copy, "content",
                CastUriResolver.Kind.CONTENT, "a.mp4");
        assertEquals(copy.getAbsolutePath(), r.slaveUri());
        assertFalse(r.isNetwork());
        r.close();
        assertFalse(copy.exists());
        assertFalse(dir.exists());
        // A real path owns nothing: close deletes nothing.
        java.io.File real = java.io.File.createTempFile(
                "cast-real", ".mp4");
        new CastUriResolver.Resolved(real.getAbsolutePath(),
                null, "content", CastUriResolver.Kind.CONTENT,
                real.getName()).close();
        assertTrue(real.exists());
        real.delete();
    }
}
