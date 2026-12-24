# NexPlayer release R8 rules (VAPT hardening).
#
# App code (neel.nex.player) is shrunk and obfuscated. Third-party
# libraries are kept whole: libVLC binds Java methods from native code
# (JNI) and ships no consumer rules; jcifs-ng / SMBJ / BouncyCastle /
# mbassador load classes by name or by annotation at runtime.
# Keep mapping.txt (app/build/outputs/mapping/<type>/) private and
# archived with every build handed to testers.

# --- libVLC (JNI) ---
-keep class org.videolan.** { *; }
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# --- SMB stacks and their crypto / logging ---
-keep class jcifs.** { *; }
-keep class com.hierynomus.** { *; }
-keep class net.engio.mbassy.** { *; }
-keep class org.bouncycastle.** { *; }
-keep class org.slf4j.** { *; }
-dontwarn jcifs.**
-dontwarn com.hierynomus.**
-dontwarn net.engio.mbassy.**
-dontwarn org.bouncycastle.**
-dontwarn org.slf4j.**
-dontwarn javax.el.**
-dontwarn org.ietf.jgss.**
-dontwarn javax.naming.**

# --- androidx.security (read-only legacy import) / Tink ---
-keep class com.google.crypto.tink.** { *; }
-dontwarn com.google.crypto.tink.**
-dontwarn com.google.errorprone.annotations.**
-dontwarn javax.annotation.**

# --- Strip verbose/debug/info logging from release ---
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static boolean isLoggable(java.lang.String, int);
}

# Readable stack traces from testers' reports (deobfuscate with mapping.txt).
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
# 6.0.0 VAPT/compat: generic signatures + inner-class metadata
# survive R8 so DexClassLoader modules reflecting on the
# contract (old modules included) link exactly as on debug.
-keepattributes Signature,InnerClasses,EnclosingMethod

# ---- .nx module contract (5.0.21 merge) -------------------------------
# Modules are compiled outside the APK against ModuleHost/NexModule
# (see tools/pack-*-nx.sh) and loaded with DexClassLoader. R8 must not
# rename or strip that API, or every module fails to link at runtime.
# Implementations (HostBridge, module entry classes) keep the interface
# method names automatically once the interfaces are kept.
-keep public interface neel.nex.player.modules.host.ModuleHost { *; }
-keep public class neel.nex.player.modules.host.ModuleHost$* { *; }
-keep public interface neel.nex.player.modules.host.ModuleHost$* { *; }
-keep public interface neel.nex.player.modules.host.NexModule { *; }
# 5.1: optional player-controls interface + its ToolButton class.
-keep public interface neel.nex.player.modules.host.NexModulePlayerControls { *; }
-keep public class neel.nex.player.modules.host.NexModulePlayerControls$* { *; }
# 5.1: optional folder-listing interface.
-keep public interface neel.nex.player.modules.host.NexModuleBrowser { *; }
# 5.1: optional settings-page interface.
-keep public interface neel.nex.player.modules.host.NexModuleSettings { *; }
# 5.1: optional subtitle-panel rows + its TrackAction class.
-keep public interface neel.nex.player.modules.host.NexModuleTrackActions { *; }
-keep public class neel.nex.player.modules.host.NexModuleTrackActions$* { *; }
# 5.2: optional file ⋮ menu rows + its ItemAction class.
-keep public interface neel.nex.player.modules.host.NexModuleItemActions { *; }
-keep public class neel.nex.player.modules.host.NexModuleItemActions$* { *; }
-keep public interface neel.nex.player.modules.host.NexModuleMediaInfo { *; }
# 5.3: optional Network rows (DLNA) + its NetworkRow class. The
# ModuleHost$Lan* types are covered by the ModuleHost$* rules above.
-keep public interface neel.nex.player.modules.host.NexModuleNetworkSource { *; }
-keep public class neel.nex.player.modules.host.NexModuleNetworkSource$* { *; }
# 5.4.9: optional Home header action + its HomeAction class.
# Missing this rule renamed the interface in 5.4.9 release, so
# Cast 2.3.2 entry class failed to link ("Didn't find class
# ...CastModule") at install.
-keep public interface neel.nex.player.modules.host.NexModuleHomeActions { *; }
-keep public class neel.nex.player.modules.host.NexModuleHomeActions$* { *; }
# Host-side implementations are called only from module code, which R8
# can't see: keep their public methods explicitly.
-keepclassmembers class * implements neel.nex.player.modules.host.ModuleHost { public *; }
-keepclassmembers class * implements neel.nex.player.modules.host.ModuleHost$* { public *; }

# --- Cast bridge (host-only, for "cast" modules) ---
# Cast is libVLC renderer + sout chromecast (kept whole by the
# org.videolan rule above); no Google Cast SDK is bundled.
# ModuleHost Cast* contract types (CastDevice/CastState/
# CastListener/CastSearch) are covered by the ModuleHost$*
# rules above; modules call them from outside the APK.
