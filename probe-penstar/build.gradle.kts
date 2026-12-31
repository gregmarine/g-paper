plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Penstar probe — a from-scratch, dependency-free app that asks a Penstar tablet, by hand, what an
// ordinary (untrusted_app) process may do with its pen, its live-ink service, its panel and its
// buttons. MainActivity uses nothing of g-paper's on purpose: every result is the device's, not ours.
// Only PencilActivity does, for the real pencil's grain, which is what it compares a live line with.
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

dependencies {
    implementation(project(":gpaper-core"))
}
