import java.io.File
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.chaquopy)
}

/** Reads `project.version` from repo-root pyproject.toml and maps it to a monotonic versionCode. */
fun readVersionFromPyproject(pyproject: java.io.File): Pair<Int, String> {
    require(pyproject.exists()) { "Missing ${pyproject.absolutePath}" }
    val text = pyproject.readText()
    val m =
        Regex("""(?m)^version\s*=\s*"([^"]+)"""")
            .find(text)
            ?: error("No version = \"…\" line in pyproject.toml")
    val raw = m.groupValues[1]
    val semverCore = raw.split("+", limit = 2).first().split("-", limit = 2).first().trim()
    val parts = semverCore.split(".").map { it.toIntOrNull() ?: 0 }
    val major = parts.getOrElse(0) { 0 }
    val minor = parts.getOrElse(1) { 0 }
    val patch = parts.getOrElse(2) { 0 }
    val code = major * 1_000_000 + minor * 1_000 + patch
    require(code in 1..2_147_483_647) { "versionCode $code out of range for Google Play" }
    return Pair(code, raw)
}

val repoRoot = rootProject.projectDir.parentFile

fun loadOptionalLocalProperty(key: String): String? {
    val candidates = listOf(
        rootProject.file("local.properties"),
        repoRoot.resolve("local.properties"),
    )
    val f = candidates.firstOrNull { it.exists() } ?: return null
    return f.inputStream().use { stream ->
        Properties().apply { load(stream) }.getProperty(key)?.trim()?.takeIf { it.isNotEmpty() }
    }
}

val pyprojectToml = repoRoot.resolve("pyproject.toml")
val (playVersionCode, playVersionName) = readVersionFromPyproject(pyprojectToml)
val keystorePropertiesFile = rootProject.file("keystore.properties")
val releaseSmokeTest = providers.gradleProperty("releaseSmokeTest").orNull == "true"

// AdMob / Play Billing overrides (optional keys in android/local.properties or repo-root local.properties):
//   admobAppId=ca-app-pub-XXXX~YYYY
//   admobBannerAdUnitId=ca-app-pub-XXXX/ZZZZ
//   admobInterstitialAdUnitId=ca-app-pub-XXXX/IIII
//   removeAdsInappProductId=remove_ads
val admobAppId = loadOptionalLocalProperty("admobAppId")
    ?: "ca-app-pub-9969776505193133~2396734674"
val admobBannerUnitId = loadOptionalLocalProperty("admobBannerAdUnitId")
    ?: "ca-app-pub-9969776505193133/7764611428"
val admobInterstitialUnitId = loadOptionalLocalProperty("admobInterstitialAdUnitId")
    ?: "ca-app-pub-9969776505193133/7014319304"
val removeAdsProductId = loadOptionalLocalProperty("removeAdsInappProductId") ?: "remove_ads"

android {
    namespace = "com.gpxpoienricher"
    compileSdk = 36

    defaultConfig {
        // Play Store application id (Kotlin sources remain under `namespace` above).
        applicationId = "org.cismypa.gpxpoienricher"
        minSdk = 26
        targetSdk = 36
        versionCode = playVersionCode
        versionName = playVersionName
        testInstrumentationRunner = if (releaseSmokeTest) {
            "com.gpxpoienricher.ReleaseEnrichmentTest"
        } else {
            "com.gpxpoienricher.audit.AuditTestRunner"
        }

        manifestPlaceholders["admobAppId"] = admobAppId
        resValue("string", "admob_banner_ad_unit_id", admobBannerUnitId)
        resValue("string", "admob_interstitial_ad_unit_id", admobInterstitialUnitId)
        buildConfigField("String", "REMOVE_ADS_INAPP_PRODUCT_ID", "\"$removeAdsProductId\"")

        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    signingConfigs {
        if (keystorePropertiesFile.exists()) {
            val props = Properties()
            keystorePropertiesFile.inputStream().use { props.load(it) }
            create("release") {
                storeFile = rootProject.file(props.getProperty("storeFile")!!)
                storePassword = props.getProperty("storePassword")!!
                keyAlias = props.getProperty("keyAlias")!!
                keyPassword = props.getProperty("keyPassword")!!
            }
        }
    }

    buildTypes {
        create("audit") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".audit"
            matchingFallbacks += "debug"
        }
        release {
            // R8 shrink + obfuscate — required by the Google Play "DEX code
            // optimization" check (obfuscation was 0% with minify disabled).
            // See proguard-rules.pro for methods looked up by name from Python.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            ndk {
                debugSymbolLevel = "SYMBOL_TABLE"
            }
            if (releaseSmokeTest) {
                signingConfig = signingConfigs.getByName("debug")
            } else if (keystorePropertiesFile.exists()) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }
    testBuildType = if (releaseSmokeTest) "release" else "audit"

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        viewBinding = true
        buildConfig = true
        resValues = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }

    sourceSets {
        named("main") {
            assets.srcDirs("src/main/assets")
        }
    }
}

chaquopy {
    defaultConfig {
        val py = listOf(
            "/opt/homebrew/opt/python@3.13/bin/python3.13",
            "/usr/bin/python3.13",
            "/usr/local/bin/python3.13",
        ).firstOrNull { File(it).canExecute() }
        buildPython(py ?: "python3.13")
        version = "3.13"
        pip {
            install("-r", "requirements.txt")
        }
    }
    sourceSets {
        getByName("main") {
            srcDir("../../src")
        }
    }
}

// Sync original YAML profiles into assets before every build — single source of truth
tasks.register<Sync>("syncProfileAssets") {
    from("../../profiles")
    into("src/main/assets/profiles")
    include("*.yaml", "*.yml")
}
tasks.named("preBuild") { dependsOn("syncProfileAssets") }

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.lifecycle.viewmodel.ktx)
    implementation(libs.lifecycle.livedata.ktx)
    implementation(libs.lifecycle.runtime.ktx)
    implementation(libs.navigation.fragment.ktx)
    implementation(libs.navigation.ui.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.play.billing.ktx)
    implementation(libs.play.services.ads)
    implementation(libs.user.messaging.platform)
    if (!releaseSmokeTest) {
        androidTestImplementation(libs.androidx.test.core)
        androidTestImplementation(libs.androidx.test.runner)
        androidTestImplementation(libs.androidx.test.junit)
    }
}
