plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val neuroCoreKeystorePath = System.getenv("NEUROCORE_KEYSTORE_PATH")
val neuroCoreKeystorePassword = System.getenv("NEUROCORE_KEYSTORE_PASSWORD")
val neuroCoreKeyAlias = System.getenv("NEUROCORE_KEY_ALIAS")
val neuroCoreKeyPassword = System.getenv("NEUROCORE_KEY_PASSWORD")
val neuroCoreReleaseSigningReady = listOf(
    neuroCoreKeystorePath, neuroCoreKeystorePassword, neuroCoreKeyAlias, neuroCoreKeyPassword
).all { !it.isNullOrBlank() }

android {
    namespace = "org.neurocore.live"
    compileSdk = 35

    defaultConfig {
        applicationId = "org.neurocore.live"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0-dev"
    }

    signingConfigs {
        if (neuroCoreReleaseSigningReady) {
            create("release") {
                storeFile = file(neuroCoreKeystorePath!!)
                storeType = "PKCS12"
                storePassword = neuroCoreKeystorePassword
                keyAlias = neuroCoreKeyAlias
                keyPassword = neuroCoreKeyPassword
            }
        }
    }

    buildTypes {
        getByName("release") {
            if (neuroCoreReleaseSigningReady) signingConfig = signingConfigs.getByName("release")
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
    implementation(platform("androidx.compose:compose-bom:2025.05.00"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    val cameraXVersion = "1.4.2"
    implementation("androidx.camera:camera-core:$cameraXVersion")
    implementation("androidx.camera:camera-camera2:$cameraXVersion")
    implementation("androidx.camera:camera-lifecycle:$cameraXVersion")
    implementation("androidx.camera:camera-view:$cameraXVersion")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
