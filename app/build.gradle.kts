plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.ruru.assistant"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.ruru.assistant"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }

    dependencies {
        implementation("ai.picovoice:porcupine-android:4.0.2")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
