plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "dev.agente.phone"
    compileSdk = 34

    defaultConfig {
        applicationId = "dev.agente.phone"
        minSdk = 30 // takeScreenshot() do serviço de acessibilidade exige Android 11+
        targetSdk = 34
        versionCode = 1
        versionName = "0.1"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}
