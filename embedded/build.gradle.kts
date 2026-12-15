plugins {
    id("com.android.application")
    kotlin("android")
    kotlin("plugin.compose")
}

// This APK is a private payload inside patched Maps, never a companion install.
// Its independent resource package and class loader preserve Maps' own libraries.
android {
    namespace = "dev.bettertripperpod"
    compileSdk = 36
    buildToolsVersion = "35.0.0"
    buildFeatures { compose = true }
    lint {
        warningsAsErrors = true
        lintConfig = rootProject.file("lint.xml")
        textReport = true
    }
    defaultConfig {
        applicationId = "dev.bettertripperpod.payload"
        minSdk = 31
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"
    }
    sourceSets {
        getByName("main") {
            manifest.srcFile("../app/src/main/AndroidManifest.xml")
            java.srcDir("../app/src/main/kotlin")
            res.srcDir("../app/src/main/res")
            assets.srcDir("../app/src/main/assets")
        }
        getByName("test") { java.srcDir("../app/src/test/kotlin") }
    }
    androidResources { additionalParameters += listOf("--package-id", "0x80") }
    buildTypes {
        debug { isDebuggable = true }
        release {
            isDebuggable = false
            isMinifyEnabled = true
            isShrinkResources = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin { jvmToolchain(17) }
dependencies {
    implementation(project(":core"))
    implementation(platform("androidx.compose:compose-bom:2025.11.01"))
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel:2.9.4")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    testImplementation("junit:junit:4.13.2")
}
