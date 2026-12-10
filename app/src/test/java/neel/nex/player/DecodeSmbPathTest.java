package neel.nex.player;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** SmbClient.decodeSmbPath — the single decode point every JCIFS
 *  operation goes through. */
public class DecodeSmbPathTest {

    @Test public void decodesSpaces() {
        assertEquals("smb://nas/share/4K Wallpaper/a b.mkv",
                SmbClient.decodeSmbPath("smb://nas/share/4K%20Wallpaper/a%20b.mkv"));
    }

    @Test public void decodesUtf8() {
        assertEquals("smb://nas/share/café.mp4",
                SmbClient.decodeSmbPath("smb://nas/share/caf%C3%A9.mp4"));
    }

    @Test public void keepsPlusSigns() {
        assertEquals("smb://nas/share/a+b.mp4", SmbClient.decodeSmbPath("smb://nas/share/a+b.mp4"));
    }

    @Test public void leavesBarePercentAlone() {
        assertEquals("smb://nas/share/100% done.mp4",
                SmbClient.decodeSmbPath("smb://nas/share/100% done.mp4"));
        assertEquals("smb://nas/share/end%2", SmbClient.decodeSmbPath("smb://nas/share/end%2"));
    }

    @Test public void neverDecodesTheHost() {
        assertEquals("smb://fe80::1%25eth0/share/a b",
                SmbClient.decodeSmbPath("smb://fe80::1%25eth0/share/a%20b"));
    }

    @Test public void keepsEncodedSlashes() {
        assertEquals("smb://nas/share/a%2Fb.mkv", SmbClient.decodeSmbPath("smb://nas/share/a%2Fb.mkv"));
        assertEquals("smb://nas/share/a%5cb.mkv", SmbClient.decodeSmbPath("smb://nas/share/a%5cb.mkv"));
    }

    @Test public void nonSmbAndRootUnchanged() {
        assertEquals("/storage/a%20b", SmbClient.decodeSmbPath("/storage/a%20b"));
        assertEquals("smb://nas", SmbClient.decodeSmbPath("smb://nas"));
    }
}
