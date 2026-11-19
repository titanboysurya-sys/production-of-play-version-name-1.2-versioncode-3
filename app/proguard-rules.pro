# ProGuard & R8 Optimization Rules
# Configured for Google Play Store release minification, obfuscation, and resource shrinking
# while safeguarding Kotlin reflection (Moshi), Firestore POJOs, Media3, Firebase App Check,
# AdMob + Meta Audience Network mediation, and Foreground Services.

# ==============================================================================
# 1. R8 OPTIMIZATION, OBFUSCATION & STACKTRACE SAFETY
# ==============================================================================

# Flatten package hierarchy and move obfuscated classes to a single compact package
-repackageclasses 'com.ritvyom.yashoraReelgenerator.obf'

# Allow R8 to expand visibility for inlining and dead-code removal
-allowaccessmodification

# Preserve essential stacktrace line numbers, Kotlin metadata, generic signatures, and annotations
-keepattributes LineNumberTable,SourceFile,Signature,InnerClasses,EnclosingMethod,*Annotation*,RuntimeVisibleAnnotations,RuntimeVisibleParameterAnnotations,RuntimeInvisibleAnnotations
-renamesourcefileattribute "SourceFile"

# CRITICAL: Preserve Kotlin Metadata, Reflection & Coroutines for KotlinJsonAdapterFactory
-keep class kotlin.Metadata { *; }
-keepclassmembers class kotlin.Metadata { *; }
-keep class kotlin.coroutines.Continuation { *; }
-keep class kotlin.reflect.jvm.internal.** { *; }
-dontwarn kotlin.reflect.**
-dontwarn java.lang.invoke.**

# Keep native JNI methods
-keepclasseswithmembernames class * {
    native <methods>;
}

# Keep Enums intact so values(), valueOf(), and Moshi enum adapters work safely
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Keep Parcelable CREATORs & Serializable classes
-keepclassmembers class * implements android.os.Parcelable {
    public static final ** CREATOR;
}
-keepclassmembers class * implements java.io.Serializable {
    static final long serialVersionUID;
    private static final java.io.ObjectStreamField[] serialPersistentFields;
    !static !transient <fields>;
    !private <fields>;
    !private <methods>;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
    java.lang.Object writeReplace();
    java.lang.Object readResolve();
}

# Strip verbose and debug logs in Play Store release builds (keep warn/error diagnostics)
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int d(...);
}

# ==============================================================================
# 2. APP ENTRYPOINTS, VIEWMODELS, SERVICES & ANDROID COMPONENTS
# ==============================================================================

-keep class com.ritvyom.yashoraReelgenerator.YashoraApplication { *; }
-keep class com.ritvyom.yashoraReelgenerator.MainActivity { *; }
-keep class com.ritvyom.yashoraReelgenerator.presentation.utils.ExportForegroundService { *; }

-keepclassmembers class * extends androidx.lifecycle.ViewModel {
    <init>(...);
}
-keepclassmembers class * extends androidx.lifecycle.AndroidViewModel {
    <init>(...);
}

# ==============================================================================
# 3. DATA MODELS, ROOM DATABASE, MOSHI & FIRESTORE SERIALIZATION
# ==============================================================================

# Room Database entities and DAOs
-dontwarn androidx.room.**
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }
-keep class * extends androidx.room.RoomDatabase { *; }
-keep class * extends androidx.room.migration.Migration { *; }

# Moshi runtime, codegen adapters & Kotlin reflection models
-dontwarn com.squareup.moshi.**
-keep class com.squareup.moshi.** { *; }
-keep class *JsonAdapter { *; }
-keep class *JsonAdapter$* { *; }
-keep @com.squareup.moshi.JsonClass class * { *; }
-keep @interface com.squareup.moshi.JsonQualifier
-keep @interface com.squareup.moshi.JsonClass
-keepclassmembers class * {
    @com.squareup.moshi.Json <fields>;
    @com.squareup.moshi.Json <methods>;
}

# Preserve app domain, API, AI, engine, and Firestore data models intact for reflection/serialization
-keep class com.ritvyom.yashoraReelgenerator.domain.models.** { *; }
-keep class com.ritvyom.yashoraReelgenerator.data.network.** { *; }
-keep class com.ritvyom.yashoraReelgenerator.data.voxeleven.** { *; }
-keep class com.ritvyom.yashoraReelgenerator.data.model.** { *; }
-keep class com.ritvyom.yashoraReelgenerator.data.ai.** { *; }
-keep class com.ritvyom.yashoraReelgenerator.data.remote.SharedProject { *; }
-keep class com.ritvyom.yashoraReelgenerator.data.remote.SharedScene { *; }
-keep class com.ritvyom.yashoraReelgenerator.data.remote.CloudScript { *; }
-keep class com.ritvyom.yashoraReelgenerator.data.local.entities.** { *; }
-keep class com.ritvyom.yashoraReelgenerator.core.model.** { *; }
-keep class com.ritvyom.yashoraReelgenerator.engine.timeline.** { *; }
-keep class com.ritvyom.yashoraReelgenerator.engine.text.** { *; }

# Lottie Animations
-dontwarn com.airbnb.lottie.**
-keep class com.airbnb.lottie.model.** { *; }
-keep class com.airbnb.lottie.** { *; }

# Retrofit, OkHttp, Okio & Coil
-dontwarn retrofit2.**
-keep class retrofit2.** { *; }
-keepclasseswithmembers class * {
    @retrofit2.http.** <methods>;
}
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn coil.**
-keep class coil.** { *; }

# ==============================================================================
# 4. GOOGLE MOBILE ADS (ADMOB) & META AUDIENCE NETWORK MEDIATION
# ==============================================================================

# Google Mobile Ads SDK, UMP Consent SDK & Privacy Sandbox AdServices
-keep public class com.google.android.gms.ads.** {
    public *;
}
-keep public class com.google.ads.mediation.** {
    public *;
}
-keep class com.google.android.ump.** { *; }
-keep class android.adservices.** { *; }
-dontwarn com.google.android.gms.ads.**
-dontwarn com.google.android.ump.**
-dontwarn android.adservices.**

# Meta Audience Network SDK & AdMob Mediation Adapter
-keep class com.google.ads.mediation.facebook.** { *; }
-keep class com.facebook.ads.** { *; }
-keep class com.facebook.ads.internal.** { *; }
-dontwarn com.facebook.ads.**
-dontwarn com.facebook.infer.annotation.**

# ==============================================================================
# 5. JETPACK COMPOSE & COROUTINES
# ==============================================================================

-dontwarn kotlinx.coroutines.**
-dontwarn androidx.compose.**
-keepclassmembers class kotlinx.coroutines.android.AndroidDispatcherFactory { *; }
-keepclassmembers class kotlinx.coroutines.android.AndroidExceptionPreHandler { *; }

# ==============================================================================
# 6. MEDIA3 TRANSFORMER, EXOPLAYER & OPENGL VIDEO ENGINE
# ==============================================================================

-dontwarn androidx.media3.**
-keep class androidx.media3.common.** { *; }
-keep class androidx.media3.exoplayer.** { *; }
-keep class androidx.media3.transformer.** { *; }
-keep class androidx.media3.effect.** { *; }
-keep class androidx.media3.ui.** { *; }
-keepclassmembers class * implements androidx.media3.common.util.GlProgram$* { *; }
-keepclassmembers class * implements androidx.media3.effect.GlEffect { *; }

# ==============================================================================
# 7. FIREBASE, APP CHECK, PLAY INTEGRITY & CREDENTIAL MANAGER
# ==============================================================================

-dontwarn com.google.firebase.**
-dontwarn com.google.android.gms.**
-dontwarn com.google.android.play.core.**
-keep class com.google.firebase.** { *; }
-keep class com.google.firebase.crashlytics.** { *; }
-dontwarn com.google.firebase.crashlytics.**
-keep class com.google.firebase.appcheck.** { *; }
-keep class com.google.android.play.core.** { *; }
-keep class com.google.android.gms.tasks.** { *; }
-keep class com.google.android.gms.auth.** { *; }
-keep class com.google.android.gms.auth.api.identity.** { *; }
-keep class com.google.android.gms.auth.api.signin.** { *; }
-keep class com.google.android.gms.common.** { *; }
-keep class androidx.credentials.** { *; }
-keep class com.google.android.libraries.identity.googleid.** { *; }
-dontwarn kotlinx.serialization.**
-keep class kotlinx.serialization.** { *; }

# ==============================================================================
# 8. SECURITY CRYPTO & ZXING QR SCANNER
# ==============================================================================

-dontwarn androidx.security.crypto.**
-keep class androidx.security.crypto.** { *; }
-dontwarn com.google.crypto.tink.**
-keep class com.google.crypto.tink.** { *; }
-dontwarn com.google.zxing.**
-keep class com.google.zxing.** { *; }
