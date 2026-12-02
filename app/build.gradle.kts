plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.chaquo.python")
}

android {
    namespace = "dev.viddown"
    compileSdk = 34

    defaultConfig {
        applicationId = "dev.viddown"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "4.0"
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    packaging { jniLibs { useLegacyPackaging = true } }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

chaquopy {
    defaultConfig {
        version = "3.12"
        pip { install("yt-dlp") }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
}
