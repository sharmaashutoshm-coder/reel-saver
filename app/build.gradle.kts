plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.reelsaver.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.reelsaver.app"
        minSdk = 24
        targetSdk = 34
        // CI passes -PversionCode=<run number> so every release is newer than the last.
        val code = (project.findProperty("versionCode") as String?)?.toIntOrNull() ?: 1
        versionCode = code
        versionName = "build-$code"
    }

    // CI supplies a fixed keystore so updates are signed with the same key every time.
    // Without one (local builds) the normal debug key is used.
    val ksPath = System.getenv("KEYSTORE_FILE")
    if (ksPath != null) {
        signingConfigs.create("ci") {
            storeFile = file(ksPath)
            storePassword = System.getenv("KEYSTORE_PASSWORD")
            keyAlias = "reelsaver"
            keyPassword = System.getenv("KEYSTORE_PASSWORD")
        }
        buildTypes.getByName("debug").signingConfig = signingConfigs.getByName("ci")
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

// No third-party dependencies: plain Android framework APIs only.
