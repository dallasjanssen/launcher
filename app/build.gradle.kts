plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.dallas.lounge"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.dallas.lounge"
        minSdk = 26
        targetSdk = 34
        // CI passes -PversionCode=<run number>, which is also the build-<number> release tag the
        // in-app updater compares against. Local builds stay at 1, so they never look newer.
        versionCode = (project.findProperty("versionCode") as? String)?.toIntOrNull() ?: 1
        // The build number is part of the name so F-Droid and Android settings show which build this is.
        versionName = "1.0.$versionCode"
    }

    // Release signing reads LOUNGE_KEYSTORE_PATH, LOUNGE_KEYSTORE_PASSWORD, LOUNGE_KEY_ALIAS and
    // LOUNGE_KEY_PASSWORD from environment variables or Gradle properties (~/.gradle/gradle.properties
    // on the Mac, repo secrets in CI), so the key never lives in the repository. Without them the
    // release build falls back to the local debug key, which can't update an installed release.
    signingConfigs {
        create("release") {
            fun setting(name: String): String? =
                (System.getenv(name) ?: providers.gradleProperty(name).orNull)?.takeIf { it.isNotBlank() }

            val path = setting("LOUNGE_KEYSTORE_PATH")
            if (path != null) {
                storeFile = file(path)
                storePassword = setting("LOUNGE_KEYSTORE_PASSWORD")
                keyAlias = setting("LOUNGE_KEY_ALIAS")
                keyPassword = setting("LOUNGE_KEY_PASSWORD")
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildTypes {
        release {
            // Shrunk and optimized, which makes Compose start several times faster than a debug build.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            val release = signingConfigs.getByName("release")
            signingConfig = if (release.storeFile != null) release else signingConfigs.getByName("debug")
        }
    }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.09.02"))
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
