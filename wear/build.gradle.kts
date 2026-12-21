plugins {
    alias(libs.plugins.android.application)
}

// Watch companion for the phone app. Same application id as the phone app so the Wearable Data Layer pairs them.
// It holds no tokens: the phone pushes cached status over and receives lock/climate requests back.
android {
    namespace = "com.bluedeck.wear"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.bluedeck"
        minSdk = 30
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release { isMinifyEnabled = false }
        debug { applicationIdSuffix = ".debug" }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.play.services.wearable)
    implementation(libs.wear.tiles)
    implementation(libs.wear.protolayout)
    implementation(libs.wear.complications)
    implementation(libs.concurrent.futures)
    implementation(libs.coroutines.android)
}
