plugins {
    id("com.android.application")
    kotlin("android")
}

android {
    namespace = "dev.aircontrol.app.android"
    compileSdk = 34

    defaultConfig {
        applicationId = "dev.aircontrol.app"
        minSdk = 24
        targetSdk = 34
        versionCode = 1
        versionName = "0.0.1"
    }

    buildFeatures {
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":shared"))
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.tencent.kuikly-open:core-render-android:2.24.0-2.1.21")
}
