# Preserve libtorrent4j JNI & SWIG native bindings
-keep class org.libtorrent4j.** { *; }
-keepclassmembers class org.libtorrent4j.** {
    native <methods>;
    *;
}
-keepnames class org.libtorrent4j.**
-dontwarn org.libtorrent4j.**

# Preserve Google Play Billing v7 client and AIDL/internal classes
-keep class com.android.billingclient.** { *; }
-keep class com.google.android.gms.internal.play_billing.** { *; }
-dontwarn com.android.billingclient.**
-dontwarn com.google.android.gms.internal.play_billing.**
