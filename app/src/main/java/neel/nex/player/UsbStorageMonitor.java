package neel.nex.player;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.storage.StorageManager;
import android.os.storage.StorageVolume;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * v2.0: USB / OTG storage detection, ported from the original VLC
 * Android source (vlc-android, commit b34e21f):
 *
 *  - application/vlc-android/src/org/videolan/vlc/ExternalMonitor.kt —
 *    a dynamically registered BroadcastReceiver for
 *    ACTION_MEDIA_MOUNTED / ACTION_MEDIA_UNMOUNTED / ACTION_MEDIA_EJECT
 *    (data scheme "file") plus UsbManager ACTION_USB_DEVICE_ATTACHED /
 *    ACTION_USB_DEVICE_DETACHED, registered in onStart and unregistered
 *    in onStop, with a scan of currently attached storages on start
 *    (checkNewStorages). A mount event carries a Uri whose path is the
 *    mount point and whose last segment is the volume UUID.
 *  - application/vlc-android/src/org/videolan/vlc/StoragesMonitor.kt —
 *    the same mount/unmount actions as a manifest receiver, for when
 *    the app is not running. NexPlayer does not need that half: the
 *    card only has to appear while the app is open, and onResume
 *    re-enumerates anyway.
 *  - application/vlc-android/src/org/videolan/vlc/gui/helpers/hf/
 *    OtgAccess.kt — for a USB device Android does NOT mount as
 *    storage, VLC asks the user to pick the drive root with
 *    ACTION_OPEN_DOCUMENT_TREE (SAF). NexPlayer's browser is
 *    file-path based and cannot browse a SAF tree, so that flow is
 *    NOT ported — the setup wizard only explains the case instead.
 *
 * VLC decides what counts through its medialibrary device list; the
 * equivalent here is Android's own StorageManager: a volume counts
 * when it is REMOVABLE, its state is MEDIA_MOUNTED, and its directory
 * exists and is readable. The internal storage is never removable,
 * so it can never appear as a USB card. A /storage scan is the
 * fallback for TVs where getStorageVolumes() is stingy (and for
 * API < 24, where StorageVolume does not exist).
 *
 * Everything here is local reads only — no network, no credentials.
 * The listener is always called on the main thread.
 */
public final class UsbStorageMonitor {

    /** One mounted removable volume. */
    public static final class UsbVolume {
        /** User-visible label ("SanDisk Ultra", "SD card", "USB storage"). */
        public final String label;
        /** Absolute mount path, e.g. /storage/1234-ABCD. */
        public final String path;
        /** StorageVolume UUID, "" when unknown. */
        public final String uuid;

        public UsbVolume(String label, String path, String uuid) {
            this.label = label;
            this.path = path;
            this.uuid = uuid == null ? "" : uuid;
        }
    }

    /** Called (main thread) whenever the set of mounted USB volumes may have changed. */
    public interface Listener {
        void onVolumesChanged(List<UsbVolume> volumes);
    }

    private UsbStorageMonitor() {}

    /** Currently mounted removable volumes, in a stable order. Never null. */
    public static List<UsbVolume> listVolumes(Context ctx) {
        Map<String, UsbVolume> out = new LinkedHashMap<>();
        // 1. StorageManager volumes (API 24+) — the authoritative list.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            try {
                StorageManager sm = (StorageManager)
                        ctx.getSystemService(Context.STORAGE_SERVICE);
                if (sm != null) {
                    for (StorageVolume v : sm.getStorageVolumes()) {
                        if (!v.isRemovable()) continue;
                        File dir = v.getDirectory();
                        if (dir == null) continue;
                        if (!Environment.MEDIA_MOUNTED.equals(
                                Environment.getExternalStorageState(dir))) continue;
                        if (!dir.isDirectory() || !dir.canRead()) continue;
                        String label = v.getDescription(ctx);
                        if (label == null || label.isEmpty()) label = "USB storage";
                        String uuid = v.getUuid();
                        out.put(dir.getAbsolutePath(),
                                new UsbVolume(label, dir.getAbsolutePath(), uuid));
                    }
                }
            } catch (Exception ignored) {
                // Fall through to the /storage scan below.
            }
        }
        // 2. Fallback: scan /storage for mounted non-emulated volumes.
        //    Skips "emulated" and "self" (the internal storage) and
        //    the primary shared storage dir, whatever it is called.
        try {
            File primary = new File(BottomNav.primaryStorageRoot(ctx));
            String primaryPath = null;
            try { primaryPath = primary.getCanonicalPath(); } catch (Exception ignored) {}
            File storage = new File("/storage");
            File[] kids = storage.listFiles();
            if (kids != null) {
                for (File f : kids) {
                    String name = f.getName();
                    if (name.equals("emulated") || name.equals("self")) continue;
                    if (!f.isDirectory() || !f.canRead()) continue;
                    if (!Environment.MEDIA_MOUNTED.equals(
                            Environment.getExternalStorageState(f))) continue;
                    if (primaryPath != null) {
                        try {
                            if (f.getCanonicalPath().equals(primaryPath)) continue;
                        } catch (Exception ignored) {}
                    }
                    String path = f.getAbsolutePath();
                    if (!out.containsKey(path)) {
                        out.put(path, new UsbVolume("USB storage", path, ""));
                    }
                }
            }
        } catch (Exception ignored) {}
        return new ArrayList<>(out.values());
    }

    /** USB devices currently attached (any kind — storage or not), for
     *  the setup wizard's OTG step. Names only, never any identifiers. */
    public static List<String> attachedUsbDevices(Context ctx) {
        List<String> out = new ArrayList<>();
        try {
            UsbManager usb = (UsbManager) ctx.getSystemService(Context.USB_SERVICE);
            if (usb == null) return out;
            for (UsbDevice d : usb.getDeviceList().values()) {
                String name = d.getProductName();
                if (name == null || name.isEmpty()) name = d.getManufacturerName();
                if (name == null || name.isEmpty()) name = "Unknown USB device";
                out.add(name);
            }
        } catch (Exception ignored) {}
        return out;
    }

    /** Register the mount/unmount + USB attach/detach receiver —
     *  exactly VLC's ExternalMonitor filters: a storage filter for
     *  MEDIA_MOUNTED / UNMOUNTED / EJECT with the "file" scheme, and
     *  a separate OTG filter for attach/detach (no data scheme —
     *  those intents carry no data, so they must NOT share the
     *  file-scheme filter). The listener fires on the main thread
     *  with the freshly enumerated volumes. Returns the receiver;
     *  pass it to unregister(). */
    public static BroadcastReceiver register(Context ctx, final Listener listener) {
        final Context app = ctx.getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        BroadcastReceiver r = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent intent) {
                final List<UsbVolume> vols = listVolumes(app);
                main.post(new Runnable() {
                    @Override public void run() { listener.onVolumesChanged(vols); }
                });
            }
        };
        IntentFilter storageFilter = new IntentFilter(Intent.ACTION_MEDIA_MOUNTED);
        storageFilter.addAction(Intent.ACTION_MEDIA_UNMOUNTED);
        storageFilter.addAction(Intent.ACTION_MEDIA_EJECT);
        storageFilter.addDataScheme("file");
        app.registerReceiver(r, storageFilter);
        IntentFilter otgFilter = new IntentFilter(UsbManager.ACTION_USB_DEVICE_ATTACHED);
        otgFilter.addAction(UsbManager.ACTION_USB_DEVICE_DETACHED);
        app.registerReceiver(r, otgFilter);
        return r;
    }

    public static void unregister(Context ctx, BroadcastReceiver r) {
        if (r == null) return;
        try { ctx.getApplicationContext().unregisterReceiver(r); } catch (Exception ignored) {}
    }
}
