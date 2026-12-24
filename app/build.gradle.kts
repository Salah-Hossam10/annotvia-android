plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.annotvia.app"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.annotvia.app"
        minSdk = 26
        targetSdk = 34
        // Raise both numbers for every new app build you publish (the website's /app/version.json uses versionCode).
        versionCode = 2
        versionName = "1.1"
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
}
