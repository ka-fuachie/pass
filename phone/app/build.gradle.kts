import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// One version for both apps. Raising it on main makes a release.
val release = rootDir.resolve("../version.txt").readText().trim()

android {
    namespace = "pass"
    compileSdk = 35
    defaultConfig {
        applicationId = "dev.fuachie.pass"
        minSdk = 30
        targetSdk = 35
        versionName = release
        versionCode = release.split(".").map(String::toInt).let { (a, b, c) -> a * 10_000 + b * 100 + c }
        // The scanner brings code for four kinds of processor. Phones have this one, and the emulator the other.
        ndk { abiFilters += (findProperty("abi") as String? ?: "arm64-v8a").split(",") }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // The check uses the same app as a release, only signed with a throwaway key.
            if (hasProperty("tryout")) signingConfig = signingConfigs.getByName("debug")
        }
    }
    buildFeatures { compose = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    packaging { resources.excludes += "META-INF/{LICENSE*,NOTICE*,AL2.0,LGPL2.1}" }
}

kotlin { compilerOptions { jvmTarget = JvmTarget.JVM_17 } }

dependencies {
    implementation(project(":link"))
    implementation(libs.core)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.material3)
    implementation(libs.camera.camera2)
    implementation(libs.camera.lifecycle)
    implementation(libs.camera.view)
    implementation(libs.barcode)
}
