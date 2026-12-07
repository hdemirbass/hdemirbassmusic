# Add project specific ProGuard rules here.
# You can control the set of applied configuration files using the
# proguardFiles setting in build.gradle.kts.
#
# For more details, see
#   http://developer.android.com/guide/developing/tools/proguard.html

# WEB_REMIX Streaming - WebView JavaScript interfaces (keep only classes/methods bridged to JS)
-keep class com.hdemirbassmusic.music.utils.sabr.EjsNTransformSolver$SolverWebView
-keepclassmembers class com.hdemirbassmusic.music.utils.sabr.EjsNTransformSolver$SolverWebView {
    @android.webkit.JavascriptInterface public *;
}
-keep class com.hdemirbassmusic.music.utils.cipher.CipherWebView
-keepclassmembers class com.hdemirbassmusic.music.utils.cipher.CipherWebView {
    @android.webkit.JavascriptInterface public *;
}
-keep class com.hdemirbassmusic.music.utils.potoken.PoTokenWebView
-keepclassmembers class com.hdemirbassmusic.music.utils.potoken.PoTokenWebView {
    @android.webkit.JavascriptInterface public *;
}
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# Keep coroutine continuation callbacks invoked across WebView bridge boundaries
-keepclassmembers class * implements kotlin.coroutines.Continuation {
    void resumeWith(java.lang.Object);
}

## Kotlin Serialization
# Keep `Companion` object fields of serializable classes.
# This avoids serializer lookup through `getDeclaredClasses` as done for named companion objects.
-if @kotlinx.serialization.Serializable class **
-keepclasseswithmembers class <1> {
    static <1>$Companion Companion;
}

# Keep `serializer()` on companion objects (both default and named) of serializable classes.
-if @kotlinx.serialization.Serializable class **
-keepclasseswithmembers class <1>$Companion {
    kotlinx.serialization.KSerializer serializer(...);
}
-if @kotlinx.serialization.Serializable class **
-keepclasseswithmembers class <1>$*$Companion {
    kotlinx.serialization.KSerializer serializer(...);
}

# Keep `INSTANCE.serializer()` of serializable objects.
-if @kotlinx.serialization.Serializable class **
-keepclasseswithmembers class <1> {
    public static ** INSTANCE;
    kotlinx.serialization.KSerializer serializer(...);
}

# @Serializable and @Polymorphic are used at runtime for polymorphic serialization.
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault

-dontwarn javax.servlet.ServletContainerInitializer
-dontwarn org.bouncycastle.jsse.BCSSLParameters
-dontwarn org.bouncycastle.jsse.BCSSLSocket
-dontwarn org.bouncycastle.jsse.provider.BouncyCastleJsseProvider
-dontwarn org.conscrypt.Conscrypt$Version
-dontwarn org.conscrypt.Conscrypt
-dontwarn org.conscrypt.ConscryptHostnameVerifier
-dontwarn org.openjsse.javax.net.ssl.SSLParameters
-dontwarn org.openjsse.javax.net.ssl.SSLSocket
-dontwarn org.openjsse.net.ssl.OpenJSSE
-dontwarn org.slf4j.impl.StaticLoggerBinder

## Rules for NewPipeExtractor
-keep class org.schabi.newpipe.extractor.services.youtube.protos.** { *; }
-keep class org.schabi.newpipe.extractor.timeago.patterns.** { *; }
-keep class org.mozilla.javascript.** { *; }
-dontwarn org.mozilla.javascript.JavaToJSONConverters
-dontwarn org.mozilla.javascript.tools.**
-keep class javax.script.** { *; }
-dontwarn javax.script.**
-dontwarn jdk.dynalink.**

## Logging (does not affect Timber)
-assumenosideeffects class android.util.Log {
    public static boolean isLoggable(java.lang.String, int);
    public static int v(...);
    public static int d(...);
}

# Optional desktop beans classes referenced transitively
-dontwarn java.beans.BeanDescriptor
-dontwarn java.beans.BeanInfo
-dontwarn java.beans.IntrospectionException
-dontwarn java.beans.Introspector
-dontwarn java.beans.PropertyDescriptor

# Kuromoji loads dictionary/tokenizer implementation classes reflectively
-keep class com.atilika.kuromoji.** { *; }

## Queue Persistence Rules (Java Serializable models)
-keep class com.hdemirbassmusic.music.models.PersistQueue { *; }
-keep class com.hdemirbassmusic.music.models.PersistPlayerState { *; }
-keep class com.hdemirbassmusic.music.models.QueueData { *; }
-keep class com.hdemirbassmusic.music.models.QueueType { *; }

-keepclassmembers class * implements java.io.Serializable {
    static final long serialVersionUID;
    private static final java.io.ObjectStreamField[] serialPersistentFields;
    private void writeObject(java.io.ObjectOutputStream);
    private void readObject(java.io.ObjectInputStream);
    java.lang.Object writeReplace();
    java.lang.Object readResolve();
}

## UCrop (keep Activities/Views resolved via XML/reflection)
-dontwarn com.yalantis.ucrop.**
-keep class com.yalantis.ucrop.UCropActivity { *; }
-keep class com.yalantis.ucrop.view.** { *; }

## Google Cast OptionsProvider referenced by name in gms AndroidManifest.xml
# (play-services-cast-framework and androidx.mediarouter ship their own consumer rules)
-keep class com.hdemirbassmusic.music.cast.CastOptionsProvider {
    public <init>();
}

## Kotlin Metadata (avoid keeping all of kotlin.reflect.**)
-keep class kotlin.Metadata { *; }
-dontwarn kotlin.reflect.**

## Ktor (relies on Ktor's own AAR consumer rules instead of keeping every io.ktor.** class)
-dontwarn io.ktor.**

# Keep @Serializable Shazam and Listen Together wire models without retaining unrelated logic classes
-if @kotlinx.serialization.Serializable class com.music.shazamkit.models.**
-keep class <1> { *; }
-if @kotlinx.serialization.Serializable class com.hdemirbassmusic.music.listentogether.**
-keep class <1> { *; }

# ONNX Runtime's native code looks up its Java classes (OrtException, OrtSession, ...)
# by name via JNI; renamed classes abort the process in OrtSession.createSession.
-keep class ai.onnxruntime.** { *; }

# jaudiotagger maps generic FieldKeys to format-specific frame/atom ids through static
# enum tables (TagOptionSingleton / *Frames), and readers are resolved per extension.
-keep class org.jaudiotagger.** { *; }
-dontwarn org.jaudiotagger.**

# smbj / mbassador reference desktop-only javax.el and Kerberos (GSS) classes that Android does not ship.
-dontwarn javax.el.**
-dontwarn org.ietf.jgss.**
