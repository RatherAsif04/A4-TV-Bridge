# ==============================================================================
# A4 TV Bridge (dev.a4tvbridge.app) — R8 / ProGuard Configuration
# Optimized for KADB Wireless ADB, SPAKE2 Pairing, Conscrypt TLS 1.3,
# Bouncy Castle RSA/X.509 Certs, and Reflection-Based Android TV Components
# ==============================================================================

# ------------------------------------------------------------------------------
# 1. Stack Trace Debuggability & Attributes
# ------------------------------------------------------------------------------
-renamesourcefileattribute SourceFile
-keepattributes SourceFile,LineNumberTable,Signature,InnerClasses,EnclosingMethod,*Annotation*

# ------------------------------------------------------------------------------
# 2. Android Manifest & Android TV / System Entrypoints
# ------------------------------------------------------------------------------
# Main Activity & Leanback Android TV Launcher entrypoint
-keep class dev.a4tvbridge.independent.BridgeActivity { *; }

# Foreground Services (Screen Recording & Sleep Timer countdown)
-keep class dev.a4tvbridge.independent.ScreenRecordService { *; }
-keep class dev.a4tvbridge.independent.SleepTimerService { *; }

# Quick Settings TileService & Home Screen AppWidgetProvider
-keep class dev.a4tvbridge.independent.TvQuickTileService { *; }
-keep class dev.a4tvbridge.independent.TvRemoteWidgetProvider { *; }

# Scheduled TV Routines & Macro Alarm BroadcastReceiver
-keep class dev.a4tvbridge.independent.RoutineScheduleReceiver { *; }

# Keep any additional Activity, Service, BroadcastReceiver, ContentProvider,
# Application, or BackupAgent subclasses registered via reflection
-keep public class * extends android.app.Activity
-keep public class * extends android.app.Service
-keep public class * extends android.content.BroadcastReceiver
-keep public class * extends android.content.ContentProvider
-keep public class * extends android.service.quicksettings.TileService
-keep public class * extends android.appwidget.AppWidgetProvider

# ------------------------------------------------------------------------------
# 3. Reflection-Based Android TV Views, Canvas Components, Animators & Enums
# ------------------------------------------------------------------------------
# Keep custom View and ViewGroup subclasses in A4 TV Bridge (Glyph, RemotePad,
# TouchPreview, VirtualTrackpadView, BottomSheetLayout, ConnectionPulseDot,
# ThermalSparklineView, UsageDonutChartView, UsageRankedBarChartView,
# UsageScatterChartView, Gauge, MonitorTrend, etc.) and their setter/getter
# properties invoked via ObjectAnimator or layout/reflection hooks
-keep class dev.a4tvbridge.independent.Glyph { *; }
-keep class dev.a4tvbridge.independent.BottomSheetLayout { *; }
-keep class dev.a4tvbridge.independent.ConnectionPulseDot { *; }
-keep class dev.a4tvbridge.independent.VirtualTrackpadView { *; }
-keep class dev.a4tvbridge.independent.ThermalSparklineView { *; }
-keep class dev.a4tvbridge.independent.UsageDonutChartView { *; }
-keep class dev.a4tvbridge.independent.UsageRankedBarChartView { *; }
-keep class dev.a4tvbridge.independent.UsageScatterChartView { *; }

-keepclassmembers class * extends android.view.View {
    public <init>(android.content.Context);
    public <init>(android.content.Context, android.util.AttributeSet);
    public <init>(android.content.Context, android.util.AttributeSet, int);
    public <init>(android.content.Context, android.util.AttributeSet, int, int);
    void set*(***);
    *** get*();
}

# Keep Kotlin & Java Enum reflection methods (Panel, Mark, ReleaseApp,
# AppCategory, RoutineStepType, TvRotationPreset, etc.)
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
    public static ** getEntries();
}

# Keep Parcelable CREATORs & Serializable fields
-keepclassmembers class * implements android.os.Parcelable {
    public static final ** CREATOR;
}

# Keep TvConnection & core ADB data models used across coroutines and UI sheets
-keep class dev.a4tvbridge.independent.TvConnection { *; }
-keep class dev.a4tvbridge.independent.TvAddress { *; }
-keep class dev.a4tvbridge.independent.TvAddress$Companion { *; }
-keep class dev.a4tvbridge.independent.TvIdentity { *; }
-keep class dev.a4tvbridge.independent.ActiveTvConnectionHolder { *; }

# ------------------------------------------------------------------------------
# 4. KADB (com.flyfishxu.kadb), SPAKE2 Wireless Pairing & Okio KeyStore
# ------------------------------------------------------------------------------
# KADB uses reflection and dynamic protocol/certificate loading for ADB streams,
# sync services, shell channels, OkioFilePrivateKeyStore, and Android 11+
# Wireless Debugging pairing (SPAKE2+ & Curve25519).
-keep class com.flyfishxu.kadb.** { *; }
-keep interface com.flyfishxu.kadb.** { *; }
-dontwarn com.flyfishxu.kadb.**

# SPAKE2+ & Curve25519 cryptographic primitives used during 6-digit Wi-Fi pairing
-keep class cafe.cryptography.** { *; }
-keep interface cafe.cryptography.** { *; }
-dontwarn cafe.cryptography.**

# Okio FileSystem & Path classes used by OkioFilePrivateKeyStore
-keep class okio.** { *; }
-dontwarn okio.**

# ------------------------------------------------------------------------------
# 5. Conscrypt TLS 1.3 Provider & Native JNI Bindings (org.conscrypt)
# ------------------------------------------------------------------------------
# Conscrypt bridges Java JSSE/SSLEngine to native BoringSSL via JNI reflection.
# Renaming native methods or internal SSLParametersImpl classes breaks ADB TLS.
-keep class org.conscrypt.** { *; }
-keep interface org.conscrypt.** { *; }
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}
-dontwarn org.conscrypt.**

# ------------------------------------------------------------------------------
# 6. Bouncy Castle JCA Provider & RSA / X.509 / PKCS#8 / PEM (org.bouncycastle)
# ------------------------------------------------------------------------------
# KadbCert dynamically looks up RSA key generators, X.509 certificate builders,
# SHA digests, AES/PBE ciphers, and PKCS12/BC keystores through JCA reflection.
# Only the required provider packages are kept so R8 can shrink unused PQC/TLS
# algorithms and keep the release APK compact.
-keep class org.bouncycastle.jce.provider.BouncyCastleProvider { *; }
-keep class org.bouncycastle.jcajce.provider.config.** { *; }
-keep class org.bouncycastle.jcajce.provider.util.** { *; }
-keep class org.bouncycastle.jcajce.provider.asymmetric.RSA** { *; }
-keep class org.bouncycastle.jcajce.provider.asymmetric.rsa.** { *; }
-keep class org.bouncycastle.jcajce.provider.asymmetric.X509** { *; }
-keep class org.bouncycastle.jcajce.provider.asymmetric.x509.** { *; }
-keep class org.bouncycastle.jcajce.provider.asymmetric.util.** { *; }
-keep class org.bouncycastle.jcajce.provider.digest.SHA1** { *; }
-keep class org.bouncycastle.jcajce.provider.digest.SHA256** { *; }
-keep class org.bouncycastle.jcajce.provider.digest.SHA384** { *; }
-keep class org.bouncycastle.jcajce.provider.digest.SHA512** { *; }
-keep class org.bouncycastle.jcajce.provider.digest.MD5** { *; }
-keep class org.bouncycastle.jcajce.provider.symmetric.AES** { *; }
-keep class org.bouncycastle.jcajce.provider.symmetric.PBE** { *; }
-keep class org.bouncycastle.jcajce.provider.symmetric.util.** { *; }
-keep class org.bouncycastle.jcajce.provider.keystore.PKCS12** { *; }
-keep class org.bouncycastle.jcajce.provider.keystore.BC** { *; }
-keep class org.bouncycastle.jcajce.provider.keystore.pkcs12.** { *; }
-keep class org.bouncycastle.jcajce.provider.keystore.bc.** { *; }
-keep class org.bouncycastle.jcajce.provider.drbg.** { *; }
-keep class org.bouncycastle.jcajce.util.** { *; }
-keep class org.bouncycastle.openssl.** { *; }
-keep class org.bouncycastle.operator.** { *; }
-keep class org.bouncycastle.cert.** { *; }
-keep class org.bouncycastle.pkcs.** { *; }
-keep class org.bouncycastle.asn1.x509.** { *; }
-keep class org.bouncycastle.asn1.pkcs.** { *; }
-keep class org.bouncycastle.asn1.x500.** { *; }
-keep class org.bouncycastle.asn1.oiw.** { *; }
-keep class org.bouncycastle.asn1.nist.** { *; }

# ------------------------------------------------------------------------------
# 7. Kotlin Coroutines & AndroidX Core Reflection Safety
# ------------------------------------------------------------------------------
-keepnames class kotlinx.coroutines.internal.MainDispatcherFactory {}
-keepnames class kotlinx.coroutines.CoroutineExceptionHandler {}
-keepclassmembers class kotlinx.coroutines.** {
    volatile <fields>;
}
-keep class androidx.core.content.FileProvider { *; }

# ------------------------------------------------------------------------------
# 8. Suppress Harmless Optional Desktop / JVM-Only Reference Warnings
# ------------------------------------------------------------------------------
-dontwarn org.bouncycastle.**
-dontwarn javax.naming.**
-dontwarn java.lang.invoke.**
-dontwarn org.codehaus.mojo.animal_sniffer.**
-dontwarn sun.misc.**
-dontwarn kotlinx.coroutines.**
