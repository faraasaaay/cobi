# Foundation's exported JNI symbols include the owning Java class and method names.
-keepclasseswithmembernames,includedescriptorclasses class com.mocharealm.foundation.audio.** {
    native <methods>;
}

# Native code constructs these values by class name and exact constructor signature.
-keep,allowoptimization class com.mocharealm.foundation.audio.TrackMetadata {
    public <init>(java.lang.String, java.lang.String, java.lang.String, java.lang.String, java.lang.String, int, int, int, long);
}
-keep,allowoptimization class com.mocharealm.foundation.audio.PlaybackStatus {
    public <init>(long, long, boolean, float, long);
}

# Preserve useful retrace locations; library consumer rules handle serialization and Ktor.
-keepattributes SourceFile,LineNumberTable

# YouTube engine: Rhino, NewPipeExtractor, InnerTubeX, QuickJS, and PoToken JS bridge.
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.** { *; }
-keep class org.schabi.newpipe.** { *; }
-keep class com.grack.nanojson.** { *; }
-keep class org.jsoup.** { *; }
-keep class com.metrolist.** { *; }
-keep class com.dokar.quickjs.** { *; }
-keep @kotlinx.serialization.Serializable class com.mocharealm.bell.data.youtube.** { *; }
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# Desktop-only JVM APIs referenced by Rhino/extractor paths not executed on Android.
-dontwarn java.beans.**
-dontwarn java.lang.management.**
-dontwarn javax.script.**
-dontwarn jdk.dynalink.**
