# Add project specific ProGuard rules here.
# Keep source file and line numbers for readable release crash stack traces.
-keepattributes SourceFile,LineNumberTable
-keepattributes *Annotation*, Signature, InnerClasses, EnclosingMethod

# Moshi codegen adapters & @JsonClass DTOs (data.remote & domain.model)
-keep @com.squareup.moshi.JsonClass class com.example.data.remote.** {
    <init>(...);
    <fields>;
}
-keep @com.squareup.moshi.JsonClass class com.example.domain.model.** {
    <init>(...);
    <fields>;
}
-keep @com.squareup.moshi.JsonClass class * {
    <init>(...);
    <fields>;
}
-keep class **JsonAdapter {
    public <init>(com.squareup.moshi.Moshi);
    public <init>(com.squareup.moshi.Moshi, java.lang.reflect.Type[]);
}
-keepclasseswithmembers class * {
    @com.squareup.moshi.Json <fields>;
}

# Type-safe Navigation Compose @Serializable routes
-keep class com.example.ui.navigation.** { *; }

# Kotlinx Serialization runtime serializers & @SerialName fields
-keep,includedescriptorclasses class com.example.**$$serializer { *; }
-keepclassmembers class com.example.ui.navigation.** {
    *** Companion;
}
-keepclasseswithmembers class com.example.ui.navigation.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclassmembers class * {
    @kotlinx.serialization.SerialName <fields>;
}

# Keep only Android Manifest-registered WallpaperService entry points (allow R8 to shrink internals & Media3)
-keep public class com.example.service.AnimeLiveWallpaperService { public <init>(); }
-keep public class com.example.service.AnimeLiveWallpaperAlternateService { public <init>(); }
-keep public class com.example.service.SpatialLiveWallpaperService { public <init>(); }
-keep public class com.example.service.SpatialLiveWallpaperAlternateService { public <init>(); }
-dontwarn androidx.media3.decoder.**

# Strip verbose, debug, and info logs in release builds
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
