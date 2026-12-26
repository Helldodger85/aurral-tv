plugins {
    id("com.android.application")
}

// Release signing comes from the environment (GitHub Secrets in CI). Without it, the
// local debug key is used.
val keystorePath: String? = System.getenv("KEYSTORE_FILE")

android {
    namespace = "com.aurral.tv"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.aurral.tv"
        minSdk = 26      // Android 8.0; covers the TCL C835 (11) and Google TV Streamer (14+)
        targetSdk = 35
        versionCode = 2
        versionName = "1.1.0"
    }

    signingConfigs {
        if (!keystorePath.isNullOrEmpty()) {
            create("release") {
                storeFile = file(keystorePath)
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("io.github.adam-stott-dev:android-app-auto-update:1.1.1")
}
