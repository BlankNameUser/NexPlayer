package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;

/** Saved SMB logins: the JSON store and the one-time move from the
 *  pre-3.4 "host|share|user|pass" strings. */
public class SavedServersTest {

    @Test public void jsonRoundTripKeepsPipesInEveryField() {
        List<Prefs.SavedServer> in = Arrays.asList(
                new Prefs.SavedServer("nas.local", "Media|4K", "me|you", "ab|cd|ef"));
        List<Prefs.SavedServer> out = Prefs.parseServersJson(Prefs.serversToJson(in));
        assertEquals(1, out.size());
        assertEquals("nas.local", out.get(0).host);
        assertEquals("Media|4K", out.get(0).share);
        assertEquals("me|you", out.get(0).user);
        assertEquals("ab|cd|ef", out.get(0).pass);
    }

    @Test public void corruptJsonMeansNoSavedLogins() {
        assertTrue(Prefs.parseServersJson("{not json").isEmpty());
        assertTrue(Prefs.parseServersJson("").isEmpty());
        assertTrue(Prefs.parseServersJson(null).isEmpty());
    }

    @Test public void entriesWithoutHostAreSkipped() {
        List<Prefs.SavedServer> out = Prefs.parseServersJson(
                "[{\"host\":\"\",\"user\":\"a\"},{\"host\":\"pc\",\"user\":\"b\"},5]");
        assertEquals(1, out.size());
        assertEquals("pc", out.get(0).host);
    }

    @Test public void legacyMigrationRecoversPasswordContainingPipe() {
        List<Prefs.SavedServer> out = Prefs.parseLegacyServers(
                new HashSet<>(Arrays.asList("192.168.1.5|share|neel|ab|cd")));
        assertEquals(1, out.size());
        assertEquals("ab|cd", out.get(0).pass);
        assertEquals("neel", out.get(0).user);
        assertEquals("share", out.get(0).share);
    }

    @Test public void legacyMigrationDropsGuestAndBrokenEntries() {
        List<Prefs.SavedServer> out = Prefs.parseLegacyServers(new HashSet<>(Arrays.asList(
                "guesthost|share||",   // guest: never a saved login
                "|share|user|pass",    // no host
                "onlyhost",            // malformed
                "pc|s|u|p")));
        assertEquals(1, out.size());
        assertEquals("pc", out.get(0).host);
    }

    @Test public void legacyMigrationHandlesMissingPassword() {
        List<Prefs.SavedServer> out = Prefs.parseLegacyServers(
                new HashSet<>(Arrays.asList("pc|s|u")));
        assertEquals(1, out.size());
        assertEquals("", out.get(0).pass);
    }

    @Test public void legacyNullSetIsEmpty() {
        assertTrue(Prefs.parseLegacyServers(null).isEmpty());
    }
}
