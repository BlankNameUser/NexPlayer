package neel.nex.player;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/** 4.5.0: host identity for the Forget total wipe — case, port,
 *  percent-encoding and trailing-dot variants are one host; local
 *  keys and other hosts never match; libVLC keystore lines are
 *  identified by their base64 server value. */
public class DataWipeTest {

    private static Set<String> hosts(String... h) {
        Set<String> out = new HashSet<>();
        Collections.addAll(out, h);
        return out;
    }

    @Test public void normalizesVariants() {
        assertEquals("nas", DataWipe.normalizeHost("NAS"));
        assertEquals("nas", DataWipe.normalizeHost("nas:445"));
        assertEquals("nas", DataWipe.normalizeHost("smb://user:pass@NAS./share/film.mkv"));
        assertEquals("192.168.1.10", DataWipe.normalizeHost("192.168.1.10:445"));
        assertEquals("my nas", DataWipe.normalizeHost("my%20nas"));
        assertEquals("fe80::1", DataWipe.normalizeHost("[fe80::1]:445"));
        assertEquals("fe80::1", DataWipe.normalizeHost("fe80::1"));
        assertEquals("", DataWipe.normalizeHost(null));
        assertEquals("", DataWipe.normalizeHost("  "));
    }

    @Test public void keyMatching() {
        Set<String> nas = hosts("nas");
        assertTrue(DataWipe.keyMatchesHosts("smb://NAS/share/film.mkv", nas));
        assertTrue(DataWipe.keyMatchesHosts("smb://nas:445/share/", nas));
        assertTrue(DataWipe.keyMatchesHosts("smb://user@nas/share/", nas));
        assertFalse(DataWipe.keyMatchesHosts("smb://other/share/film.mkv", nas));
        assertFalse(DataWipe.keyMatchesHosts("/storage/emulated/0/film.mkv", nas));
        assertFalse(DataWipe.keyMatchesHosts("content://media/1", nas));
        assertNull(DataWipe.hostOfKey("/storage/emulated/0/film.mkv"));
    }

    @Test public void tagsFollowHostIdentity() {
        assertEquals(DataWipe.tagForUri("smb://NAS/share/a.mkv"),
                DataWipe.tagForUri("smb://nas:445/other/b.mkv"));
        assertFalse(DataWipe.tagForUri("smb://nas/share/a.mkv")
                .equals(DataWipe.tagForUri("smb://other/share/a.mkv")));
        assertEquals(DataWipe.localTag(), DataWipe.tagForUri("/storage/a.mkv"));
    }

    @Test public void keystoreLineMatching() {
        // {protocol:smb,user:alice,server:nas}:secret  (base64 values)
        String line = "{protocol:c21i,user:YWxpY2U=,server:bmFz}:c2VjcmV0\n";
        assertTrue(DataWipe.keystoreLineMatches(line, hosts("nas")));
        assertFalse(DataWipe.keystoreLineMatches(line, hosts("other")));
        // Non-SMB protocol for the same host is left alone.
        String http = "{protocol:aHR0cA==,user:YWxpY2U=,server:bmFz}:c2VjcmV0\n";
        assertFalse(DataWipe.keystoreLineMatches(http, hosts("nas")));
        // Garbage never matches.
        assertFalse(DataWipe.keystoreLineMatches("not a keystore line", hosts("nas")));
        assertFalse(DataWipe.keystoreLineMatches(null, hosts("nas")));
    }

    @Test public void base64Decode() {
        assertEquals("nas", DataWipe.decodeBase64("bmFz"));
        assertEquals("alice", DataWipe.decodeBase64("YWxpY2U="));
        assertNull(DataWipe.decodeBase64("!!!"));
    }
}
