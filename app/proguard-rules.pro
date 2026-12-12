# Preserve libtorrent4j JNI & SWIG native bindings without blocking R8 shrinking
-keep class org.libtorrent4j.swig.** { *; }
-keepclassmembers class org.libtorrent4j.** {
    native <methods>;
}
-keepnames class org.libtorrent4j.**
-dontwarn org.libtorrent4j.**
