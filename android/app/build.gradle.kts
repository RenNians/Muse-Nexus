plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "dev.ringagent.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.ringagent.app"
        minSdk = 28
        targetSdk = 35
        versionCode = 3
        versionName = "0.4.0-butler"
    }

    buildFeatures {
        compose = true
    }

    androidResources {
        noCompress += "onnx"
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
    implementation(project(":core-protocol"))
    implementation(project(":core-network"))
    implementation(project(":core-media"))
    implementation(project(":feature-call"))
    implementation(project(":feature-wakeup"))
    implementation(project(":feature-root"))

    // 本地 sherpa-onnx 安卓预编译 AAR（放入 android/app/libs/sherpa-onnx.aar）
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar"))))

    // Meta 官方 Muse Gadget SDK 安卓 Kotlin 实现（含 Noise XX、BLE 配对、原生双向 Opus 实时语音与离线唤醒）
    implementation("com.github.nuitsjp.muse-gadget-android:media-rtc:v0.5.0")
    implementation("com.github.nuitsjp.muse-gadget-android:wakeword:v0.5.0")

    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
}
