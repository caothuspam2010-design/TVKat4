# Media3 / ExoPlayer proguard rules
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**

# TVKat4 Models & Settings (serialized with Gson / Serializable)
-keep class com.tvkat4.tv.model.** { *; }
-keep class com.tvkat4.tv.data.AppSettings$** { *; }
-keep class com.tvkat4.tv.util.AppErrorLogger$ErrorEntry { *; }

# Gson
-keepattributes Signature
-keepattributes *Annotation*
-keep class com.google.gson.** { *; }

# TLSSocketFactory SNI reflection for Android 4.4 KitKat
-keepclassmembers class javax.net.ssl.SSLSocket {
    public void setHostname(java.lang.String);
    public void setUseSessionTickets(boolean);
}

# OkHttp
-keep class okhttp3.** { *; }
-dontwarn okhttp3.**

# Glide
-keep public class * implements com.github.bumptech.glide.module.GlideModule
-keep class * extends com.github.bumptech.glide.module.AppGlideModule {
    <init>(...);
}
-keep public enum com.github.bumptech.glide.load.ImageHeaderParser$** {
    **[] $VALUES;
    public *;
}
