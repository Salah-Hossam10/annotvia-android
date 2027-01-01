plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.gms.google-services") version "4.4.2"   // v1.5 alerts: reads app/google-services.json
}

// v1.5 clear words when the Firebase file is missing, or the wrong one was put here
file("google-services.json").let { f ->
    if (!f.exists()) throw GradleException("Put google-services.json (from Firebase) in the app folder, next to build.gradle.kts, then build again.")
    if (f.readText().contains("private_key")) throw GradleException("This is the secret server key, not google-services.json. Delete it from GitHub, and make a new server key in Firebase.")
}

android {
    namespace = "com.annotvia.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.annotvia.app"
        minSdk = 26
        targetSdk = 34
        // Raise both numbers for every new app build you publish (the website's /app/version.json uses versionCode).
        versionCode = 6
        versionName = "1.5"
        buildConfigField("String", "PORTAL", "\"https://panel.annotvia.com\"")
    }

    signingConfigs {
        create("release") {
            // The key comes from the GitHub secrets (see the workflow); it must stay the same for every build,
            // otherwise phones refuse to install the new version over the old one.
            storeFile = file("release.jks")
            storePassword = System.getenv("KEYSTORE_PASSWORD") ?: ""
            keyAlias = "annotvia"
            keyPassword = System.getenv("KEYSTORE_PASSWORD") ?: ""
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("release")
        }
    }

    buildFeatures { buildConfig = true }

    // don't let a lint warning stop the build; the app is checked on real phones
    lint {
        checkReleaseBuilds = false
        abortOnError = false
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.browser:browser:1.8.0")
    // v1.5 alerts when the app is closed (no analytics, nothing else from Firebase)
    implementation("com.google.firebase:firebase-messaging:24.0.3")
}
