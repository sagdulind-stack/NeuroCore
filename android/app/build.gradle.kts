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
    namespace = "org.neurocore.app"
    compileSdk = 35
    defaultConfig {
        applicationId = "org.neurocore.app"
        ndk { abiFilters += listOf("arm64-v8a") }
        minSdk = 26
        targetSdk = 35
        versionCode = 9 + (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0)
        versionName = "0.9.0-dev"
        externalNativeBuild { cmake { cppFlags += listOf("-std=c++20", "-fexceptions", "-frtti") } }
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
    buildFeatures { compose = true }
    externalNativeBuild { cmake { path = file("../../core/CMakeLists.txt"); version = "3.22.1" } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.05.00"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.0")
    implementation("androidx.camera:camera-core:1.4.2")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("com.github.k2-fsa.sherpa-onnx:sherpa-onnx:v1.13.5")
    testImplementation("junit:junit:4.13.2")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
