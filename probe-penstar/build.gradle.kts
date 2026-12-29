plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Penstar probe — a from-scratch, dependency-free app that asks a Penstar tablet, by hand, what an
// ordinary (untrusted_app) process may do with its pen, its live-ink service, its panel and its
// buttons. It depends on nothing in g-paper on purpose: every result is the device's, not ours.
android {
    namespace = "com.symmetricalpalmtree.gpaper.probepenstar"
    compileSdk = 35
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "com.symmetricalpalmtree.gpaper.probepenstar"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "0.1"
        ndk { abiFilters += "arm64-v8a" }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
