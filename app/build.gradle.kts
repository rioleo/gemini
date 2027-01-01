plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

import java.util.Properties

val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}
val defaultGeminiKey = (localProps.getProperty("GEMINI_API_KEY") ?: "").replace("\"", "\\\"")
val defaultGoogleClientId = (localProps.getProperty("GOOGLE_OAUTH_CLIENT_ID") ?: "").replace("\"", "\\\"")
val allowDebugIntentProvisioning = (
    providers.gradleProperty("allowDebugIntentProvisioning").orNull
        ?: localProps.getProperty("ALLOW_DEBUG_INTENT_PROVISIONING")
        ?: "false"
    ).equals("true", ignoreCase = true)

android {
    namespace = "com.geminicharm"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.geminicharm"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "1.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "DEFAULT_GEMINI_API_KEY", "\"$defaultGeminiKey\"")
        buildConfigField("String", "DEFAULT_GOOGLE_OAUTH_CLIENT_ID", "\"$defaultGoogleClientId\"")
        buildConfigField("boolean", "ALLOW_DEBUG_INTENT_PROVISIONING", allowDebugIntentProvisioning.toString())
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.04.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.biometric:biometric:1.1.0")

    // Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.1")

    // OkHttp for Gemini Live API WebSocket + REST calls
    implementation("com.squareup.okhttp3:okhttp:4.12.0")

    // Native Google Sign-In / Authorization + Chrome Custom Tabs for OAuth 2.0 PKCE
    implementation("com.google.android.gms:play-services-auth:21.3.0")
    implementation("androidx.browser:browser:1.8.0")

    // CameraX for "Show, Don't Tell" live vision, photo snaps & short MP4 video clips
    val cameraVersion = "1.4.2"
    implementation("androidx.camera:camera-core:$cameraVersion")
    implementation("androidx.camera:camera-camera2:$cameraVersion")
    implementation("androidx.camera:camera-lifecycle:$cameraVersion")
    implementation("androidx.camera:camera-view:$cameraVersion")
    implementation("androidx.camera:camera-video:$cameraVersion")

    // On-device bundled ML Kit Face Detection for subtle front-camera star cluster gaze parallax
    implementation("com.google.mlkit:face-detection:16.1.7")

    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("junit:junit:4.13.2")
}
