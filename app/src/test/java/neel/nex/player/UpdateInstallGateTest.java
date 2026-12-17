package neel.nex.player;

import static org.junit.Assert.*;

import java.io.File;
import java.io.FileOutputStream;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class UpdateInstallGateTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();
    private File updates;
    private final List<String> perm = Arrays.asList("app-update");

    @Before public void setUp() throws Exception {
        updates = tmp.newFolder("files", "updates");
    }

    private static File touch(File f) throws Exception {
        f.getParentFile().mkdirs();
        try (FileOutputStream o = new FileOutputStream(f)) { o.write(1); }
        return f;
    }

    @Test public void refusedWithoutPermission() throws Exception {
        File apk = touch(new File(updates, "a.apk"));
        assertEquals("This module is not allowed to install updates.",
                UpdateInstallGate.check(Collections.<String>emptyList(), apk, updates));
        assertEquals("This module is not allowed to install updates.",
                UpdateInstallGate.check(null, apk, updates));
    }

    @Test public void refusedOutsideFolder() throws Exception {
        File apk = touch(new File(updates.getParentFile(), "vault/a.apk"));
        assertEquals("The update file must be in the updates folder.",
                UpdateInstallGate.check(perm, apk, updates));
        assertEquals("The update file must be in the updates folder.",
                UpdateInstallGate.check(perm, null, updates));
    }

    @Test public void refusedDotDotEscape() throws Exception {
        touch(new File(updates.getParentFile(), "x.apk"));
        File sneaky = new File(updates, "../x.apk");
        assertEquals("The update file must be in the updates folder.",
                UpdateInstallGate.check(perm, sneaky, updates));
    }

    @Test public void refusedMissing() {
        assertEquals("The downloaded update is missing.",
                UpdateInstallGate.check(perm, new File(updates, "gone.apk"), updates));
    }

    @Test public void allowedInside() throws Exception {
        assertNull(UpdateInstallGate.check(perm, touch(new File(updates, "a.apk")), updates));
    }
}
