plugins {
    id("com.android.application")
    kotlin("android")
}

android {
    namespace = "com.koski.watchnote"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.koski.watchnote"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
}
