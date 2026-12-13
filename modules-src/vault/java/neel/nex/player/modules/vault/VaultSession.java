package neel.nex.player.modules.vault;

/** Vault session + navigation state. Session lives only while
 *  inside the vault section; leaving ends it. Navigation state
 *  (folder, search, sort, scroll) survives lock/unlock while the
 *  app process lives, so re-authentication restores exact place. */
final class VaultSession {
    static boolean unlocked;
    static String folder = "";
    static String search = "";
    static int sort; // 0 name, 1 newest, 2 size
    static int scrollIndex;
    static int scrollOffset;
    private VaultSession() {}
    static void lock() { unlocked = false; }
}
