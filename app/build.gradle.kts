plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "ai.novamp.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "ai.novamp.app"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0-foundation"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}
