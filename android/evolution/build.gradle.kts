plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val storePath = System.getenv("NEUROCORE_KEYSTORE_PATH")
val storePasswordValue = System.getenv("NEUROCORE_KEYSTORE_PASSWORD")
val keyAliasValue = System.getenv("NEUROCORE_KEY_ALIAS")
val keyPasswordValue = System.getenv("NEUROCORE_KEY_PASSWORD")
val releaseSigningReady = listOf(storePath, storePasswordValue, keyAliasValue, keyPasswordValue)
    .all { !it.isNullOrBlank() }

android {
    namespace = "org.neurocore.evolution"
    compileSdk = 35

    defaultConfig {
        applicationId = "org.neurocore.evolution"
        minSdk = 26
        targetSdk = 35
        versionCode = 1 + (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0)
        versionName = "0.1.0-evolution"
    }

    signingConfigs {
        if (releaseSigningReady) {
            create("release") {
                storeFile = file(storePath!!)
                storeType = "PKCS12"
                storePassword = storePasswordValue
                keyAlias = keyAliasValue
                keyPassword = keyPasswordValue
            }
        }
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            if (releaseSigningReady) signingConfig = signingConfigs.getByName("release")
        }
    }

    buildFeatures { compose = true }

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
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
