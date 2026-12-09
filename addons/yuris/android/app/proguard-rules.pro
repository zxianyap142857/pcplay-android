# The engine library finds these classes and methods by name (JNI).
-keep class org.yuris.kernel.** { *; }
# Release builds: no verbose, debug or info log lines.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
