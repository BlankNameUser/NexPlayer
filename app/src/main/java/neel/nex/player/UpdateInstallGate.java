package neel.nex.player;

import java.io.File;
import java.util.List;

/** 5.1: the pure checks in front of ModuleHost.installAppUpdate, in
 *  order: the module declared "app-update"; the file is (canonically)
 *  inside files/updates/; the file exists. Package + signer are
 *  checked after this by SecUtil.verifyUpdateApk (needs Android). */
final class UpdateInstallGate {
    private UpdateInstallGate() {}
    static final String PERMISSION = "app-update";

    /** Null when allowed, else a plain-words reason. */
    static String check(List<String> permissions, File apk, File updatesDir) {
        if (permissions == null || !permissions.contains(PERMISSION))
            return "This module is not allowed to install updates.";
        if (apk == null || !PlayerModuleSlots.insideDir(apk, updatesDir))
            return "The update file must be in the updates folder.";
        if (!apk.isFile()) return "The downloaded update is missing.";
        return null;
    }
}
