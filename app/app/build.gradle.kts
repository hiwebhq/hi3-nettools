plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.hi3.nettools"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.hi3.nettools"
        minSdk = 26          // Android 8.0 — adaptive icons + modern APIs
        targetSdk = 35
        versionCode = 62
        versionName = "0.60.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures {
        compose = true
        buildConfig = true   // expose VERSION_CODE/VERSION_NAME for the in-app updater
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.okhttp)
    implementation(libs.jsch)   // on-device SSH client for the interactive terminal
    implementation(libs.usb.serial)   // USB-serial driver (FTDI/CP210x/CH34x/PL2303/CDC-ACM) for the serial console
    debugImplementation(libs.androidx.ui.tooling)
}
