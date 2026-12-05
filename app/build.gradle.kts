plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.chaquo.python")
}

android {
    namespace = "dev.viddown"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.viddown"
        minSdk = 26
        targetSdk = 35
        versionCode = 102
        versionName = "6.7.1"
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    signingConfigs {
        create("kalici") {
            storeFile = rootProject.file("keys/viddown.jks")
            storePassword = "viddown2026"
            keyAlias = "viddown"
            keyPassword = "viddown2026"
        }
    }

    buildTypes {
        debug {
            // Her CI kosusunda anahtar degismesin: kalici anahtarla imzala
            signingConfig = signingConfigs.getByName("kalici")
        }
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("kalici")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { buildConfig = true }
    packaging { jniLibs { useLegacyPackaging = true } }
}

chaquopy {
    defaultConfig {
        version = "3.12"
        pip {
            install("yt-dlp")
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.fragment:fragment-ktx:1.8.2")
    implementation("io.coil-kt:coil:2.7.0")
    implementation("androidx.work:work-runtime-ktx:2.9.1")
}
