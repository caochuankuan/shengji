plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.shengji.asr"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.shengji.asr"
        minSdk = 26
        targetSdk = 35
        versionCode = 4
        versionName = "1.0.3"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Signed with the local debug key so the release APK can be sideloaded directly.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.systemProperty("java.library.path", rootProject.file("native/build/host").absolutePath)
            it.systemProperty("shengji.models", rootProject.file("app/src/main/assets/models").absolutePath)
            it.systemProperty("shengji.audio", System.getenv("SHENGJI_TEST_AUDIO") ?: "")
            it.systemProperty("shengji.extra", System.getenv("SHENGJI_TEST_MODELS") ?: "")
            it.maxHeapSize = "2g"
            it.forkEvery = 1 // the native library can be bound to only one class loader per JVM
        }
    }
}

// Fetch bundled models and build the native engine when they are missing.
val prepareNative by tasks.registering(Exec::class) {
    workingDir = rootDir
    commandLine(
        "bash", "-c",
        "scripts/fetch-models.sh && { [ -f app/src/main/jniLibs/arm64-v8a/libshengji.so ] || scripts/build-native.sh arm64-v8a; }",
    )
}
tasks.named("preBuild") { dependsOn(prepareNative) }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation("androidx.test:core:1.6.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
