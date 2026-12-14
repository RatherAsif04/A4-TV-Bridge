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
# 2. Android Manifest & System Entrypoints
# ------------------------------------------------------------------------------
# Keep manifest-registered Android component class names and constructors only,
# allowing R8 to shrink, inline, and optimize internal methods and fields.
-keep public class * extends android.app.Activity { public <init>(); }
-keep public class * extends android.app.Service { public <init>(); }
-keep public class * extends android.content.BroadcastReceiver { public <init>(); }
-keep public class * extends android.content.ContentProvider { public <init>(); }
-keep public class * extends android.service.quicksettings.TileService { public <init>(); }
-keep public class * extends android.appwidget.AppWidgetProvider { public <init>(); }

# ------------------------------------------------------------------------------
# 3. Parcelable & Enum Reflection Safety
# ------------------------------------------------------------------------------
-keepclassmembers class * implements android.os.Parcelable {
    public static final ** CREATOR;
}

# ------------------------------------------------------------------------------
# 4. KADB (com.flyfishxu.kadb) & SPAKE2 Wireless Pairing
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

# Okio is called directly without reflection; allow R8 to shrink unused Okio classes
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
