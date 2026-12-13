plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.gms.google-services")
}

android {
    namespace = "com.daveg27.huddle"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.daveg27.huddle"
        minSdk = 26
        targetSdk = 36
        versionCode = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toInt()
        versionName = "1.0.${System.getenv("GITHUB_RUN_NUMBER") ?: "0"}"
    }

    // The signing key is NOT in this public repo: GitHub Actions writes it from the HUDDLE_KEYSTORE secret.
    val ks = file("../huddle.keystore")
    signingConfigs {
        create("huddle") {
            storeFile = ks
            storePassword = System.getenv("HUDDLE_KEY_PASS")?.takeIf { it.isNotBlank() } ?: "huddlekey"
            keyAlias = "huddle"
            keyPassword = System.getenv("HUDDLE_KEY_PASS")?.takeIf { it.isNotBlank() } ?: "huddlekey"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            if (ks.exists()) signingConfig = signingConfigs.getByName("huddle")
        }
    }

    // side = the APK you install yourself (in-app updater, extra alarm/battery permissions)
    // play = the Google Play bundle (Play does the updates; only permissions Play allows)
    flavorDimensions += "dist"
    productFlavors {
        create("side") { dimension = "dist"; buildConfigField("boolean", "PLAY", "false") }
        create("play") { dimension = "dist"; buildConfigField("boolean", "PLAY", "true") }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    composeOptions { kotlinCompilerExtensionVersion = "1.5.14" }
    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }
    packaging { resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" } }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.06.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.2")
    implementation("androidx.work:work-runtime-ktx:2.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.8.1")

    // Firebase: anonymous sign-in + Firestore for the family's locations
    implementation(platform("com.google.firebase:firebase-bom:33.5.1"))
    implementation("com.google.firebase:firebase-auth")
    implementation("com.google.firebase:firebase-firestore")

    // Sign in with Google (keeps your place in the family if you change or reset your phone)
    implementation("androidx.credentials:credentials:1.3.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.3.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")

    // Battery-friendly location
    implementation("com.google.android.gms:play-services-location:21.3.0")

    // Google Maps (the main map; key comes from google-services.json) - free on phones
    implementation("com.google.android.gms:play-services-maps:19.0.0")

    // Map (OpenStreetMap, no key needed) - fallback, and the place picker
    implementation("org.osmdroid:osmdroid-android:6.1.20")
}
