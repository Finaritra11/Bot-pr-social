plugins {
id("com.android.application")
id("org.jetbrains.kotlin.android")
}

android {
namespace = "com.prsocial.app"
compileSdk = 35

defaultConfig {
    applicationId = "com.prsocial.app"
    minSdk = 24
    targetSdk = 35
    versionCode = 1
    versionName = "1.0"

buildConfigField(
    "String",
    "APP_ACCESS_KEY",
    "\"${project.findProperty("APP_ACCESS_KEY") ?: ""}\""
)

    buildConfigField(
        "String",
        "API_KEY",
        "\"${project.findProperty("API_KEY") ?: ""}\""
    )

    buildConfigField(
        "String",
        "API_BASE_URL",
        "\"https://prsocial-api.ralalasoaaimenadia.workers.dev\""
    )
}

buildFeatures {
    buildConfig = true
    viewBinding = true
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

}

dependencies {
implementation("androidx.core:core-ktx:1.15.0")
implementation("androidx.appcompat:appcompat:1.7.0")
implementation("com.google.android.material:material:1.12.0")
implementation("androidx.constraintlayout:constraintlayout:2.2.0")

implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")

implementation("com.squareup.okhttp3:okhttp:4.12.0")

implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")

}
