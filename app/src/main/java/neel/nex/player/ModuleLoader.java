package neel.nex.player;

import android.content.Context;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dalvik.system.DexClassLoader;
import neel.nex.player.modules.host.NexModule;
import neel.nex.player.modules.host.NxPackage;

/** Real .nx loader (host side). Installed modules live in private
 *  storage files/modules/<id>.nx, read-only, verified (manifest +
 *  dex signature, contract version) on install AND on every load.
 *  Each module loads through its own DexClassLoader whose parent
 *  is the app classloader: contract types are shared, module code
 *  is isolated and never part of the APK. Author fingerprint is
 *  pinned per module id — an update signed by a different key is
 *  refused. Official modules match a pinned official fingerprint;
 *  anything else is community and gets the warning screen. */
public final class ModuleLoader {
    /** Official module author key fingerprint (SHA-256 of the
     *  RSA public key). Private key lives outside the source tree. */
    static final String OFFICIAL_FINGERPRINT =
            "029233afe05c63531ab3f6dd20b96491360f99d34091329e59281095d0992921";

    public static final class Loaded {
        public final NxPackage.Manifest manifest;
        public final NexModule module;
        public final File file;
        public final String fingerprint;
        public final boolean official;
        public final byte[] icon;   // optional module artwork
        public final byte[] banner; // optional module artwork
        public final java.util.Map<String, byte[]> assets;
        Loaded(NxPackage.Manifest m, NexModule mod, File f, String fp,
                byte[] icon, byte[] banner,
                java.util.Map<String, byte[]> assets) {
            manifest = m; module = mod; file = f; fingerprint = fp;
            this.icon = icon; this.banner = banner; this.assets = assets;
            official = OFFICIAL_FINGERPRINT.equals(fp);
        }
    }

    private static final Map<String, Loaded> LOADED = new LinkedHashMap<>();
    private static boolean scanned;

    private ModuleLoader() {}

    public static File modulesDir(Context c) {
        File d = new File(c.getFilesDir(), "modules");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    /** Installed .nx files on disk (loaded or not). The Modules
     *  toggle may only turn off when this is zero. */
    public static int installedCount(Context c) {
        File[] f = modulesDir(c).listFiles((d, n) -> n.endsWith(".nx"));
        return f == null ? 0 : f.length;
    }

    public static synchronized List<Loaded> installed(Context c) {
        if (!scanned) { scanned = true; scan(c); }
        return new ArrayList<>(LOADED.values());
    }

    public static synchronized Loaded byId(Context c, String id) {
        installed(c);
        return LOADED.get(id);
    }

    private static void scan(Context c) {
        File[] files = modulesDir(c).listFiles((d, n) -> n.endsWith(".nx"));
        if (files == null) return;
        Arrays.sort(files, (a, b) -> a.getName().compareTo(b.getName()));
        for (File f : files) {
            try { load(c, f); }
            catch (Exception e) {
                android.util.Log.w("NexModules", "load refused " + f.getName() + ": " + e.getMessage());
            }
        }
    }

    private static Loaded load(Context c, File file) throws Exception {
        NxPackage.Parsed p = NxPackage.parseAndVerify(readFile(file));
        NxPackage.checkContract(p.manifest);
        NxPackage.checkHost(p.manifest, BuildConfig.VERSION_CODE);
        file.setReadOnly(); // Android 14+ dynamic-code rule
        File opt = new File(c.getCodeCacheDir(), "modules-opt");
        if (!opt.exists()) opt.mkdirs();
        DexClassLoader cl = new DexClassLoader(file.getAbsolutePath(),
                opt.getAbsolutePath(), null,
                ModuleLoader.class.getClassLoader());
        Class<?> cls = cl.loadClass(p.manifest.entry);
        Object instance = cls.getDeclaredConstructor().newInstance();
        if (!(instance instanceof NexModule))
            throw new IOException("Module entry does not implement the contract");
        NexModule module = (NexModule) instance;
        // Per-module bridge: service slot / picker scoped to this id.
        module.onLoad(new HostBridge(p.manifest.id, p.manifest.permissions));
        Loaded loaded = new Loaded(p.manifest, module, file, p.fingerprint, p.icon, p.banner, p.assets);
        LOADED.put(p.manifest.id, loaded);
        return loaded;
    }

    /** Verify a picked .nx without installing (warning screen). */
    public static NxPackage.Parsed inspect(byte[] bytes) throws Exception {
        NxPackage.Parsed p = NxPackage.parseAndVerify(bytes);
        NxPackage.checkContract(p.manifest);
        NxPackage.checkHost(p.manifest, BuildConfig.VERSION_CODE);
        return p;
    }

    public static boolean isOfficial(String fingerprint) {
        return OFFICIAL_FINGERPRINT.equals(fingerprint);
    }

    /** Install verified bytes. Returns true if loaded live, false
     *  if it replaced an already-loaded module (restart to load
     *  the new code — the old class stays in memory until then). */
    public static synchronized boolean install(Context c, byte[] bytes) throws Exception {
        NxPackage.Parsed p = inspect(bytes);
        File dest = new File(modulesDir(c), p.manifest.id + ".nx");
        boolean replacing = LOADED.containsKey(p.manifest.id);
        if (dest.isFile()) {
            NxPackage.Parsed old = NxPackage.parseAndVerify(readFile(dest));
            if (!old.fingerprint.equals(p.fingerprint))
                throw new IOException("Update is signed by a different author key — refused");
        }
        File tmp = new File(modulesDir(c), p.manifest.id + ".nx.tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(bytes);
            out.getFD().sync();
        }
        if (dest.exists()) { dest.setWritable(true); dest.delete(); }
        if (!tmp.renameTo(dest)) { tmp.delete(); throw new IOException("Could not store module"); }
        dest.setReadOnly();
        if (replacing) return false;
        load(c, dest);
        return true;
    }

    /** Remove a loaded module's file after its onRemove hook has
     *  succeeded. The class stays in memory unreachable until the
     *  process dies; every slot hook stops reaching it now. */
    /** Signed asset bytes of a loaded module, or null. */
    public static synchronized byte[] asset(String moduleId, String name) {
        Loaded l = LOADED.get(moduleId);
        return l == null ? null : l.assets.get(name);
    }

    public static synchronized void deleteFile(Context c, Loaded loaded) throws IOException {
        // Deleting a Themes module restores the previous theme.
        if (c != null) ThemeEngine.clear(c, loaded.manifest.id);
        // Force-stop any module foreground service first, so no
        // server/socket outlives its module (delete flow already
        // ran onRemove; this is the host-side belt and braces).
        ModuleForegroundService.forceStop(loaded.manifest.id, "delete");
        // 5.1: the module's feature switches go with it.
        if (c != null) ModuleFeatureStore.wipe(c, loaded.manifest.id);
        // 5.1: its attention dot goes with it.
        ModuleAttention.clear(c, loaded.manifest.id);
        PlayerEventHub.DEFAULT.register(loaded.manifest.id, null, null);
        // 5.3: its LAN searches stop with it.
        LanMedia.stopAll(loaded.manifest.id);
        LOADED.remove(loaded.manifest.id);
        loaded.file.setWritable(true);
        if (loaded.file.exists() && !loaded.file.delete())
            throw new IOException("Could not delete module file");
    }

    static byte[] readFile(File f) throws IOException {
        if (f.length() > NxPackage.MAX_BYTES) throw new IOException("Module file too large");
        byte[] data = new byte[(int) f.length()];
        try (FileInputStream in = new FileInputStream(f)) {
            int off = 0, n;
            while (off < data.length && (n = in.read(data, off, data.length - off)) > 0)
                off += n;
            if (off != data.length) throw new IOException("Short read on module file");
        }
        return data;
    }
}
