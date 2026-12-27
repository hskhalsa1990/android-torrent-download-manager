plugins {
    id("com.android.application") version "8.7.0"
    id("org.jetbrains.kotlin.android") version "2.0.21"
}
android {
    signingConfigs.getByName("debug") {
        storeFile = file("key.p12"); storeType = "pkcs12"
        storePassword = "android"; keyAlias = "k"; keyPassword = "android"
    }
    namespace = "com.example.dm"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.example.dm"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
dependencies {
    implementation("org.libtorrent4j:libtorrent4j-android-arm64:2.1.0-37")
    implementation("org.libtorrent4j:libtorrent4j-android-arm:2.1.0-37")
}
