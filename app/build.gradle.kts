import java.io.File
import java.util.Base64

plugins {
    id("com.android.application")
    kotlin("android")
}

val buildNumber: Int = (findProperty("buildNumber") as String?)?.toIntOrNull() ?: 1
val ksB64: String? = System.getenv("KS_B64")?.takeIf { it.isNotBlank() }

android {
    namespace = "com.koski.watchnote"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.koski.watchnote"
        minSdk = 26
        targetSdk = 34
        versionCode = buildNumber
        versionName = "1.0.$buildNumber"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        buildConfig = true
    }

    signingConfigs {
        if (ksB64 != null) {
            create("shared") {
                val keyFile = File.createTempFile("watchnote", ".jks")
                keyFile.writeBytes(Base64.getDecoder().decode(ksB64))
                storeFile = keyFile
                storePassword = "watchnote-store-pass"
                keyAlias = "watchnote"
                keyPassword = "watchnote-store-pass"
            }
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("shared") ?: signingConfigs.getByName("debug")
        }
    }
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("androidx.core:core-ktx:1.13.1")
}
