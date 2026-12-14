plugins {
    id("com.android.application")
}

android {
    namespace = "com.example.gpskeeper"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.example.gpskeeper"
        minSdk = 31
        targetSdk = 36
        versionCode = 4
        versionName = "1.3.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.19.1")
    implementation("androidx.appcompat:appcompat:1.8.0")
    implementation("androidx.car.app:app:1.7.0")
    implementation("androidx.lifecycle:lifecycle-livedata-core:2.11.0")
}
