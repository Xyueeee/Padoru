plugins {
    id("com.android.application")
}

android {
    namespace = "com.padoru.controller"
    compileSdk {
        version = release(37) { minorApiLevel = 0 }
    }

    defaultConfig {
        applicationId = "com.padoru.controller"
        minSdk = 28 // First version where an app can act as a Bluetooth HID device
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.1"
    }

    // Set by release.ps1. Without it, release builds are left unsigned.
    val keystore = providers.environmentVariable("PADORU_KEYSTORE").orNull
    if (keystore != null) {
        val password = providers.environmentVariable("PADORU_KEY_PASSWORD").get()
        signingConfigs.create("release") {
            storeFile = file(keystore)
            storePassword = password
            keyAlias = "padoru"
            keyPassword = password
        }
        buildTypes.getByName("release") { signingConfig = signingConfigs.getByName("release") }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(project(":core"))
}
