# R8 (minify + obfuscation) is enabled in build.gradle.kts for the release
# build type (Google Play "DEX code optimization" requirement).
#
# Coverage:
# - Chaquopy generates keep rules for Java classes imported by Python. The
#   Python bridge also calls a method on a callback object passed from Kotlin.
# - AndroidX, play-services-ads, billing-ktx, and UMP ship their own consumer
#   rules.
# - Gson model classes and OkHttp are covered by the explicit rules below.

# Keep real line numbers in release stack traces so Play-deobfuscated crash
# reports point at actual source lines (retraced with mapping.txt).
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
-keepattributes Signature
-keepattributes *Annotation*

# Python resolves this callback method by name on an object passed by Kotlin.
-keep,allowoptimization class com.gpxpoienricher.LogCallback {
    public void onLog(java.lang.String);
}

# Room instantiates WorkManager's generated database by name during app startup.
# Its consumer rules keep the class but leave the reflective constructor unprotected.
-keep,allowoptimization class androidx.work.impl.WorkDatabase_Impl {
    public <init>();
}

# Keep Gson model classes
-keep class com.gpxpoienricher.data.** { *; }

# OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**
