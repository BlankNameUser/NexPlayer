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
