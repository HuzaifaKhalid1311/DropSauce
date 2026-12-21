-optimizationpasses 8
-dontobfuscate

-assumenosideeffects class kotlin.jvm.internal.Intrinsics {
	public static void checkExpressionValueIsNotNull(...);
	public static void checkNotNullExpressionValue(...);
	public static void checkReturnedValueIsNotNull(...);
	public static void checkFieldIsNotNull(...);
	public static void checkParameterIsNotNull(...);
	public static void checkNotNullParameter(...);
}

-dontwarn okhttp3.internal.platform.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn com.google.j2objc.annotations.**
-dontwarn coil3.PlatformContext

-keep class org.koitharu.kotatsu.settings.about.changelog.ChangelogFragment

-keep class org.koitharu.kotatsu.core.exceptions.* { *; }
-keep class org.koitharu.kotatsu.core.prefs.ScreenshotsPolicy { *; }

-keep class org.acra.security.NoKeyStoreFactory { *; }
-keep class org.acra.config.DefaultRetryPolicy { *; }
-keep class org.acra.attachment.DefaultAttachmentProvider { *; }
-keep class org.acra.sender.JobSenderService

# Preference XML and FragmentManager may instantiate fragments by class name.
-keep class org.koitharu.kotatsu.**Fragment { public <init>(); }

# ============================================================
# Shizuku user service
# Instantiated via Class.newInstance() by Shizuku's ServiceStarter
# in a separate process; the app never references its constructor
# or methods directly, so R8 would otherwise strip them and the
# service process dies with InstantiationException.
# ============================================================
-keep class org.koitharu.kotatsu.extensions.install.shizuku.** { *; }

# ============================================================
# Mihon Extension Support
# Extensions are separate APKs loaded at runtime via
# ChildFirstPathClassLoader. They depend on these host classes.
# ============================================================

# Keep attributes needed for reflection and serialization
-keepattributes Signature
-keepattributes Annotation
-keepattributes InnerClasses
-keepattributes EnclosingMethod
-keepattributes RuntimeVisibleAnnotations
-keepattributes RuntimeVisibleParameterAnnotations

# Tachiyomi / Mihon API classes
-keep class eu.kanade.tachiyomi.** { *; }
-keep interface eu.kanade.tachiyomi.** { *; }
-keepclassmembers class eu.kanade.tachiyomi.** {
    public <init>(...);
    public protected *;
}
-keep class tachiyomi.core.common.** { *; }
-keep interface tachiyomi.core.common.** { *; }
-keepclassmembers class tachiyomi.core.common.** {
    public <init>(...);
    public protected *;
}

# Injekt dependency injection (used by extensions via injectLazy)
# fullType<T>() (behind addSingletonFactory<T>, get<T>, injectLazy<T>) makes an anonymous
# `object : FullTypeReference<T>() {}` at each call site, and Injekt reads T back from its generic
# superclass. Unkept, R8 full mode merges those classes and drops the signature, and extension loading
# throws "TypeReference constructed without actual type information". The broad mihon.compat keep used
# to cover KotoInjektBridge's by accident.
-keep,allowobfuscation class * extends uy.kohesive.injekt.api.FullTypeReference
-keep class uy.kohesive.injekt.** { *; }
-keep interface uy.kohesive.injekt.** { *; }
-keepclassmembers class uy.kohesive.injekt.** {
    public <init>(...);
    public protected *;
}

# RxJava (used by legacy extension API)
-keep class rx.** { *; }
-keep interface rx.** { *; }
-dontwarn rx.**

# QuickJS (used by Mihon's JavaScriptEngine and directly by some extensions)
-keep class app.cash.quickjs.** { *; }
-keepclassmembers class app.cash.quickjs.** {
    public <init>(...);
    public protected *;
}

# OkHttp and Okio (used by extensions)
-keep class okhttp3.** { *; }
-keep interface okhttp3.** { *; }
-keepclassmembers class okhttp3.** {
    public <init>(...);
}
-keep class okio.** { *; }
-keep interface okio.** { *; }
-dontwarn okio.**
-dontwarn okhttp3.**

# zstd JNI (okhttp3.zstd CompressionInterceptor) — native code resolves
# ZstdCompressor/ZstdDecompressor via JNI FindClass, invisible to R8.
-keep class com.squareup.zstd.** { *; }

# UniFile (used by Mihon DiskUtil signatures)
-keep class com.hippo.unifile.** { *; }
-keep interface com.hippo.unifile.** { *; }
-dontwarn com.hippo.unifile.**

# Jsoup (used by ParsedHttpSource)
-keep class org.jsoup.** { *; }
-keepclassmembers class org.jsoup.** {
    public <init>(...);
}
-dontwarn com.google.re2j.**

# kotlinx.serialization (used by some extensions)
-keep class kotlinx.serialization.** { *; }
-keepclassmembers class kotlinx.serialization.** { *; }
-keepclasseswithmembers class * {
    @kotlinx.serialization.Serializable <methods>;
}
-keepclassmembers @kotlinx.serialization.Serializable class * {
    *** Companion;
}
-keepclassmembers class **$$serializer {
    *** INSTANCE;
}

# xmlutil (nl.adaptivity.xmlutil) — used by extensions that parse XML manga sites
-keep class nl.adaptivity.xmlutil.** { *; }
-keep interface nl.adaptivity.xmlutil.** { *; }
-keepclassmembers class nl.adaptivity.xmlutil.** { *; }
-keep public enum nl.adaptivity.xmlutil.EventType { *; }
-dontwarn nl.adaptivity.xmlutil.**

# Dalvik ClassLoader (used by ChildFirstPathClassLoader)
-keep class dalvik.system.** { *; }
-dontwarn dalvik.system.**

# Application class (Injekt injects Application instances)
-keep class android.app.Application { *; }
-keepclassmembers class * extends android.app.Application {
    public <init>(...);
}

# SharedPreferences (ConfigurableSource uses it)
-keep class android.content.SharedPreferences { *; }
-keep interface android.content.SharedPreferences$** { *; }

# Kotlin stdlib
-keep class kotlin.** { *; }
-keep interface kotlin.** { *; }
-dontwarn kotlin.**

# Kotlin LazyKt
-keep class kotlin.LazyKt { *; }
-keep class kotlin.LazyKt__LazyJVMKt { *; }
-keep class kotlin.LazyKt__LazyKt { *; }
-keep class kotlin.SynchronizedLazyImpl { *; }
-keep class kotlin.UnsafeLazyImpl { *; }

# Kotlin reflection
-keep class kotlin.reflect.** { *; }
-dontwarn kotlin.reflect.**

# Kotlin coroutines (extensions-lib 1.5+)
-keep class kotlinx.coroutines.** { *; }
-dontwarn kotlinx.coroutines.**

# AndroidX Preference (ConfigurableSource settings screen)
-keep class androidx.preference.** { *; }
-keep interface androidx.preference.** { *; }
-keepclassmembers class androidx.preference.** {
    public <init>(...);
    public protected *;
}

# Preserve AppCompat optional menu icon method name for release reflection fallback.
-keepclassmembers class androidx.appcompat.view.menu.** {
    void setOptionalIconsVisible(boolean);
}
