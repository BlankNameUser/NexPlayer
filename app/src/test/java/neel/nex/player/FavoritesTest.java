package neel.nex.player;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** "label|uri" favourite entries: the URI is found even when the
 *  folder name itself contains '|'. */
public class FavoritesTest {

    @Test public void splitsPlainEntry() {
        assertEquals("Movies", Prefs.favoriteLabel("Movies|/storage/emulated/0/Movies"));
        assertEquals("/storage/emulated/0/Movies", Prefs.favoriteUri("Movies|/storage/emulated/0/Movies"));
    }

    @Test public void labelWithPipeLocal() {
        String e = "A|B|/storage/emulated/0/A|B";
        assertEquals("A|B", Prefs.favoriteLabel(e));
        assertEquals("/storage/emulated/0/A|B", Prefs.favoriteUri(e));
    }

    @Test public void labelWithPipeSmb() {
        String e = "Show | Season 1|smb://nas/share/Show | Season 1/";
        assertEquals("Show | Season 1", Prefs.favoriteLabel(e));
        assertEquals("smb://nas/share/Show | Season 1/", Prefs.favoriteUri(e));
    }

    @Test public void entryWithoutSeparatorIsAllUri() {
        assertEquals("weird", Prefs.favoriteUri("weird"));
        assertEquals("weird", Prefs.favoriteLabel("weird"));
    }
}
