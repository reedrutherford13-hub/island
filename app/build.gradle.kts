plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// The permanent signing key comes from GitHub secrets at build time and is never stored in the repo.
// Without it the build still works, signed with a throwaway key (and the workflow says so loudly).
val keystoreFile = System.getenv("JARVIS_KEYSTORE")?.let { file(it) }?.takeIf { it.exists() }
val keyPassword = System.getenv("JARVIS_KEY_PASSWORD") ?: ""

android {
    namespace = "com.example.island"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.example.island"
        minSdk = 26
        targetSdk = 33
        versionCode = 6
        versionName = "6.0-phase1"
        // the S25 is a 64-bit ARM phone; leaving out other chips keeps the APK small
        ndk { abiFilters += listOf("arm64-v8a") }
    }
    signingConfigs {
        if (keystoreFile != null) {
            create("permanent") {
                storeFile = keystoreFile
                storePassword = keyPassword
                keyAlias = "jarvis"
                this.keyPassword = keyPassword
            }
        }
    }
    buildTypes {
        getByName("debug") {
            if (keystoreFile != null) signingConfig = signingConfigs.getByName("permanent")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    testOptions { unitTests.isReturnDefaultValues = true }
    // compress the engine's native libraries inside the APK (about 30 MB down to about 11 MB)
    packaging { jniLibs { useLegacyPackaging = true } }
}

dependencies {
    // unpacks the downloadable model packs (.tar.bz2). 1.24.0 has no extra dependencies;
    // every pack is SHA-256 checked before it is unpacked, so only known files are ever parsed.
    implementation("org.apache.commons:commons-compress:1.24.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20231013") // the real org.json for unit tests (android.jar only has stubs)
}
