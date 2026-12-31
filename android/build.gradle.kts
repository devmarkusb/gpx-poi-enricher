// AGP 9.5's built-in Kotlin pulls KGP 2.2.10, which cannot read the Kotlin
// 2.4 metadata in play-services-ads 25.6.0. Pin a newer KGP (official
// mechanism for AGP 9.0–9.5: developer.android.com/build/migrate-to-built-in-kotlin).
buildscript {
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.21")
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.chaquopy) apply false
}
