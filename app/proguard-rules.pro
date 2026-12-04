# Release builds: strip verbose, debug and info logging so nothing about the
# user's files ends up in the system log.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}

# Apache Commons Compress references optional codecs we do not ship.
-dontwarn org.apache.commons.compress.**
-dontwarn org.brotli.dec.**
-dontwarn com.github.luben.zstd.**
-dontwarn org.objectweb.asm.**
-dontwarn java.lang.invoke.**
-keep class org.tukaani.xz.** { *; }
