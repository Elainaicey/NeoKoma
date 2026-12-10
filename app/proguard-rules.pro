# Keep NeoSekai extension entry point class resolved reflectively via AndroidManifest
-keep class eu.kanade.tachiyomi.extension.all.neosekai.NeoSekai { <init>(); }

# Deprecated RxJava 1.x stubs inside compileOnly tachiyomix:1.6.0 are unused at runtime
-dontwarn rx.**

# Keep enums
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Injekt generic type tokens
-keepattributes Signature
-keep,allowshrinking,allowoptimization,allowobfuscation class * extends uy.kohesive.injekt.api.FullTypeReference

# kotlinx.serialization
-keepattributes RuntimeVisibleAnnotations,AnnotationDefault

-keepclassmembers @kotlinx.serialization.Serializable class ** {
    static ** Companion;
}

-if @kotlinx.serialization.Serializable class ** {
    static **$* *;
}

-keepclassmembers class <2>$<3> {
    kotlinx.serialization.KSerializer serializer(...);
}

-keepclassmembers public class **$$serializer {
    private ** descriptor;
}

-if @kotlinx.serialization.Serializable class **
-keep,allowshrinking,allowoptimization,allowobfuscation class <1>
