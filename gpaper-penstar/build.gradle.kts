plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
    id("maven-publish")
}

group = property("GPAPER_GROUP") as String
version = property("GPAPER_VERSION") as String

android {
    namespace = "com.symmetricalpalmtree.gpaper.penstar"
    compileSdk = 35

    // The panel driver (/dev/ebc) has no platform API: one small C file, as in gpaper-ratta.
    ndkVersion = "28.2.13676358"

    defaultConfig {
        minSdk = 29
        ndk { abiFilters += "arm64-v8a" }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    publishing {
        singleVariant("release") {
            withSourcesJar()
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

dependencies {
    api(project(":gpaper-core"))

    testImplementation("junit:junit:4.13.2")
}

// mavenLocal-only publishing, as every module here. Zero dependencies beyond gpaper-core.
publishing {
    publications {
        register<MavenPublication>("release") {
            afterEvaluate { from(components["release"]) }
        }
    }
}
