plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "ru.waterlily.collector"
    compileSdk = 35

    defaultConfig {
        applicationId = "ru.waterlily.collector"
        minSdk = 26
        targetSdk = 35
        versionCode = 3
        versionName = "0.3.0"
    }

    signingConfigs {
        create("waterlilyDebug") {
            storeFile = file("waterlily-debug.keystore")
            storePassword = "WaterlilyDebug2026!"
            keyAlias = "waterlily-debug"
            keyPassword = "WaterlilyDebug2026!"
        }
    }

    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("waterlilyDebug")
        }
    }

    buildFeatures {
        compose = true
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
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("cz.adaptech.tesseract4android:tesseract4android:4.9.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
