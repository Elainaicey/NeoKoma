import java.io.File

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
}

val extName = "NeoSekai"
val extPkgSuffix = "all.neosekai"
val extClass = ".NeoSekai"
val extVersionCode = 1
val extLibVersion = "1.6"
val extVersionName = "$extLibVersion.$extVersionCode"
// Content Warning: 0 = Safe, 1 = Mixed (Safe + R18/R18G), 2 = NSFW
val extContentWarning = 1

android {
    namespace = "eu.kanade.tachiyomi.extension.$extPkgSuffix"
    compileSdk = 36

    defaultConfig {
        applicationId = "eu.kanade.tachiyomi.extension.$extPkgSuffix"
        minSdk = 26
        targetSdk = 36
        versionCode = extVersionCode
        versionName = extVersionName

        manifestPlaceholders["extName"] = extName
        manifestPlaceholders["extClass"] = extClass
        manifestPlaceholders["extLibVersion"] = extLibVersion
        manifestPlaceholders["extContentWarning"] = extContentWarning
        manifestPlaceholders["extNsfwLegacy"] = 1
    }

    signingConfigs {
        val keystorePath = System.getenv("KEYSTORE_PATH")
            ?: rootProject.file("signingkey.jks").takeIf { it.exists() }?.absolutePath
        if (keystorePath != null && File(keystorePath).exists()) {
            create("release") {
                storeFile = File(keystorePath)
                storePassword = System.getenv("KEY_STORE_PASSWORD") ?: ""
                keyAlias = System.getenv("KEY_ALIAS") ?: "neokoma"
                keyPassword = System.getenv("KEY_PASSWORD") ?: ""
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = false
            proguardFiles(file("proguard-rules.pro"))
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
        debug {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11)
        }
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    lint {
        checkReleaseBuilds = false
    }

    dependenciesInfo {
        includeInApk = false
    }
}

dependencies {
    compileOnly(libs.tachiyomix)
    compileOnly(libs.injekt)
    compileOnly(libs.kotlin.stdlib)
    compileOnly(libs.coroutines.core)
    compileOnly(libs.serialization.json)
    compileOnly(libs.okhttp)
    compileOnly(libs.androidx.preference)

    testImplementation(libs.junit)
    testImplementation(libs.coroutines.core)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.serialization.json)
    testImplementation(libs.okhttp)
    testImplementation(libs.tachiyomix) {
        exclude(group = "io.reactivex")
    }
}
