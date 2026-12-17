import java.net.URL as JvmURL
import java.security.MessageDigest
import java.util.zip.ZipFile

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

val releaseStorePath = System.getenv("NEUROCORE_KEYSTORE_PATH")
val releaseStorePassword = System.getenv("NEUROCORE_KEYSTORE_PASSWORD")
val releaseAlias = System.getenv("NEUROCORE_KEY_ALIAS")
val releaseKeyPassword = System.getenv("NEUROCORE_KEY_PASSWORD")
val signingReady = listOf(releaseStorePath, releaseStorePassword, releaseAlias, releaseKeyPassword).all { !it.isNullOrBlank() }

val libXrayVersion = "v26.11.9"
val libXrayZipSha256 = "1b1aa12124a7112af983a6cea74c77f27aadc6b650acf3c5a57019619ba9fa48"
val libXrayArchive = layout.buildDirectory.file("downloads/libxray-android.zip")
val libXrayAar = layout.buildDirectory.file("generated/libXray.aar")
val prepareLibXrayAar by tasks.registering {
    inputs.property("version", libXrayVersion)
    outputs.file(libXrayAar)
    doLast {
        val archive = libXrayArchive.get().asFile
        archive.parentFile.mkdirs()
        if (!archive.exists()) {
            JvmURL("https://github.com/XTLS/libXray/releases/download/$libXrayVersion/libxray-android.zip")
                .openStream().use { input -> archive.outputStream().use { output -> input.copyTo(output) } }
        }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(archive.readBytes()).joinToString("") { "%02x".format(it.toInt() and 0xff) }
        check(digest == libXrayZipSha256) { "libXray Android archive SHA-256 mismatch: $digest" }
        val target = libXrayAar.get().asFile
        target.parentFile.mkdirs()
        var found = false
        ZipFile(archive).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (!entry.isDirectory && entry.name.substringAfterLast('/') == "libXray.aar") {
                    zip.getInputStream(entry).use { input -> target.outputStream().use { output -> input.copyTo(output) } }
                    found = true
                    break
                }
            }
        }
        check(found) { "libXray.aar was not found inside the verified official archive." }
    }
}
tasks.configureEach { if (name == "preBuild") dependsOn(prepareLibXrayAar) }

android {
    namespace = "org.neurocore.app"
    compileSdk = 35
    defaultConfig {
        applicationId = "org.neurocore.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 9 + (System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 0)
        versionName = "0.9.0-dev"
        ndk { abiFilters += listOf("arm64-v8a") }
        externalNativeBuild { cmake { cppFlags += listOf("-std=c++20", "-fexceptions", "-frtti") } }
    }
    signingConfigs {
        if (signingReady) create("release") {
            storeFile = file(releaseStorePath!!)
            storeType = "PKCS12"
            storePassword = releaseStorePassword
            keyAlias = releaseAlias
            keyPassword = releaseKeyPassword
        }
    }
    buildTypes {
        getByName("release") { if (signingReady) signingConfig = signingConfigs.getByName("release") }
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
    implementation(files(libXrayAar))
    implementation(project(":live"))
    implementation(platform("androidx.compose:compose-bom:2025.05.00"))
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")
    implementation("androidx.camera:camera-core:1.4.2")
    implementation("androidx.camera:camera-camera2:1.4.2")
    implementation("androidx.camera:camera-view:1.4.2")
    implementation("androidx.camera:camera-lifecycle:1.4.2")
    implementation("com.github.k2-fsa.sherpa-onnx:sherpa-onnx:v1.13.5")
    testImplementation("junit:junit:4.13.2")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
