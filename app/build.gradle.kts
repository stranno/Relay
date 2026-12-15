plugins { id("com.android.application"); kotlin("android") }
android {
    namespace = "relay.app"
    compileSdk = 36
    defaultConfig {
        applicationId = "relay.app"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildTypes { release { isMinifyEnabled = false } }
    splits {
        abi { isEnable = true; reset(); include("armeabi-v7a", "arm64-v8a", "x86", "x86_64"); isUniversalApk = true }
    }
}
dependencies {
    implementation(project(":core"))
    implementation("io.github.tdlib-android:core:0.1.4")
    implementation("androidx.media3:media3-exoplayer:1.6.1")
    implementation("androidx.media3:media3-ui:1.6.1")
    implementation("com.google.zxing:core:3.5.3")
}
