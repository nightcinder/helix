# Android XR compile-only extension classes are supplied on-device at runtime.
# :xr_extensions_stubs provides SAM interfaces at compile time so R8 does not
# strip androidx.xr callbacks into empty classes (wmr-companion ONY-758).
-dontwarn com.android.extensions.xr.**
-dontwarn android.extensions.xr.**
-dontwarn com.android.internal.annotations.GuardedBy

# Platform DisplayManager shadow stubs compatibility (wmr-companion ONY-557).
-keep class android.hardware.display.** { *; }

# JNI entry points called from libhelix_moonlight.so (helix_moonlight_jni.cpp)
-keep class com.onyxlens.helix.stream.MoonlightNativeBridge {
    public <methods>;
    native <methods>;
}
-keep class com.onyxlens.helix.core.model.StreamTelemetry {
    public <init>(...);
    <fields>;
}
-keep class com.onyxlens.helix.core.model.StreamTransportMode { *; }
-keep class com.onyxlens.helix.core.model.StreamCodec { *; }

# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.onyxlens.helix.**$$serializer { *; }
-keepclassmembers class com.onyxlens.helix.** {
    *** Companion;
}
-keepclasseswithmembers class com.onyxlens.helix.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Tink / Conscrypt / OkHttp
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn javax.annotation.**

# Flutter (media-plezy): FlutterEngine finds GeneratedPluginRegistrant by
# reflection, so R8 sees registerWith() as unused and strips every pub plugin
# it registers (url_launcher, etc.). Release builds then fail with
# "channel-error ... Unable to establish connection on channel" (Plex sign-in).
-keep class io.flutter.plugins.GeneratedPluginRegistrant { *; }
-keep class io.flutter.plugins.** { *; }
-keep class * implements io.flutter.embedding.engine.plugins.FlutterPlugin { *; }
