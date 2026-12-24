plugins { id("com.android.application"); kotlin("android") }
// Optional application credentials. Never include a user login token or session here.
val relayApiId = providers.environmentVariable("RELAY_API_ID").orElse("").get().trim()
val relayApiHash = providers.environmentVariable("RELAY_API_HASH").orElse("").get().trim()
require((relayApiId.isEmpty() && relayApiHash.isEmpty()) ||
    ((relayApiId.toIntOrNull() ?: 0) > 0 && relayApiHash.matches(Regex("[0-9a-fA-F]{32}")))) {
    "Set both RELAY_API_ID and RELAY_API_HASH to valid application credentials, or leave both unset."
}
val relayBuildCode = providers.environmentVariable("RELAY_BUILD_CODE").orElse("8").get().toInt()
val relayRepo = providers.environmentVariable("RELAY_UPDATE_REPO").orElse("").get().trim()
require(relayRepo.isEmpty() || relayRepo.matches(Regex("[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")))
val signingPath = providers.environmentVariable("RELAY_SIGNING_PATH").orElse("").get()
android {
    signingConfigs {
        if (signingPath.isNotEmpty()) create("relayPersistent") {
            storeFile = file(signingPath)
            storePassword = System.getenv("RELAY_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("RELAY_KEY_ALIAS")
            keyPassword = System.getenv("RELAY_KEY_PASSWORD")
        }
    }
    buildFeatures { buildConfig = true }
    sourceSets.getByName("main").assets.srcDir(rootProject.file("licenses"))
    sourceSets.getByName("main").jniLibs.srcDir(rootProject.file(".relay-ffmpeg/jniLibs"))
    namespace = "relay.app"
    compileSdk = 36
    defaultConfig {
        applicationId = "relay.app"
        minSdk = 26
        targetSdk = 34
        versionCode = relayBuildCode
        versionName = "0.1.23"
        buildConfigField("String", "UPDATE_REPO", "\"$relayRepo\"")
        buildConfigField("int", "TELEGRAM_API_ID", (relayApiId.toIntOrNull() ?: 0).toString())
        buildConfigField("String", "TELEGRAM_API_HASH", "\"$relayApiHash\"")
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildTypes {
        debug { /* Local development only; never use the distribution key. */ }
        release { isDebuggable = false; isMinifyEnabled = false; if (signingPath.isNotEmpty()) signingConfig = signingConfigs.getByName("relayPersistent") }
    }
    splits {
        abi { isEnable = true; reset(); include("armeabi-v7a", "arm64-v8a", "x86", "x86_64"); isUniversalApk = true }
    }
}
// Do not accidentally publish APKs without the native fallback for every ABI.
val verifyFfmpegLibraries by tasks.registering {
    doLast {
        for (abi in listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")) {
            val lib = rootProject.file(".relay-ffmpeg/jniLibs/$abi/libffmpegJNI.so")
            check(lib.isFile && lib.length() > 0) { "Missing $lib; run .github/scripts/build_ffmpeg.sh first." }
        }
    }
}
tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(verifyFfmpegLibraries) }

dependencies {
    implementation(project(":core"))
    implementation("androidx.core:core:1.13.1")
    implementation("androidx.window:window-java:1.4.0")
    implementation("org.tukaani:xz:1.10") // Bounded 7z metadata only
    implementation("io.github.tdlib-android:core:0.1.6")
    implementation("androidx.media3:media3-exoplayer:1.6.1")
    implementation("androidx.media3:media3-ui:1.6.1")
    implementation("androidx.media3:media3-decoder:1.6.1")
    compileOnly("org.checkerframework:checker-qual:3.13.0")
    compileOnly("org.jetbrains.kotlin:kotlin-annotations-jvm:1.9.0")
    implementation("com.google.zxing:core:3.5.4")
}
