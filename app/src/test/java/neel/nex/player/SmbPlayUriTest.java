package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import org.junit.Test;

/** SMB play URIs: a username with '@' (Microsoft account, user@domain)
 *  must not go into the URI — libsmb2 splits the decoded userinfo at
 *  the first '@' and takes the rest as the server ("Invalid address").
 *  Such logins reach libVLC as --smb-user/--smb-pwd instead (VLC reads
 *  those when the URI has no userinfo). Every other username keeps the
 *  v9 behaviour exactly. */
public class SmbPlayUriTest {
    private static final String FILE = "smb://192.168.1.41/Telegram/video one.mp4";

    @Test public void emailUserNotInUri() {
        String u = SmbClient.playUri(FILE, "someone@gmail.com", "p:a#s%s)");
        assertEquals(FILE, u);
    }

    @Test public void emailUserPasswordNeverInUri() {
        String u = SmbClient.playUri(FILE, "someone@outlook.com", "Secret*#*1");
        assertFalse(u.contains("Secret"));
        assertFalse(u.contains("Secret".replace("*", "%2A")));
    }

    @Test public void emailUserReplacesEmbeddedLogin() {
        String withOld = "smb://old:pw@192.168.1.41/Telegram/video one.mp4";
        assertEquals(FILE, SmbClient.playUri(withOld, "someone@gmail.com", "x"));
    }

    @Test public void plainUserUnchangedV9() {
        // Neel's router case: special characters in the password stay
        // percent-encoded inside the URI, exactly as before.
        String u = SmbClient.playUri("smb://192.168.1.1/usb/a.mkv", "admin", "p:a%s)");
        assertEquals("smb://admin:" + SmbClient.encodeUserinfo("p:a%s)") + "@192.168.1.1/usb/a.mkv", u);
    }

    @Test public void domainSemicolonUserUnchanged() {
        String u = SmbClient.playUri("smb://nas/share/a.mkv", "WORKGROUP;bob", "pw");
        assertEquals("smb://" + SmbClient.encodeUserinfo("WORKGROUP;bob") + ":pw@nas/share/a.mkv", u);
    }

    @Test public void noUserUnchanged() {
        assertEquals(FILE, SmbClient.playUri(FILE, "", "x"));
        assertEquals(FILE, SmbClient.playUri(FILE, null, null));
    }
}
