plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// 发布签名只从 CI/本机的临时环境变量读取，仓库中不保存 keystore 或口令。
val releaseStorePath = System.getenv("RELEASE_STORE_FILE")?.takeIf { it.isNotBlank() }

android {
    namespace = "dev.ringagent.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.ringagent.app"
        minSdk = 28
        targetSdk = 35
        versionCode = 16
        versionName = "0.8.2-beta"
        ndk {
            // 仅打包现代 64 位 ARM64 移动设备库：同步精简 sherpa-onnx 与 onnxruntime-android 的 32 位与模拟器体积。
            abiFilters += listOf("arm64-v8a")
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    signingConfigs {
        if (releaseStorePath != null) {
            create("release") {
                val storePasswordValue = System.getenv("RELEASE_STORE_PASSWORD").orEmpty()
                val aliasValue = System.getenv("RELEASE_KEY_ALIAS").orEmpty()
                val keyPasswordValue = System.getenv("RELEASE_KEY_PASSWORD").orEmpty()
                require(storePasswordValue.isNotBlank() && aliasValue.isNotBlank() && keyPasswordValue.isNotBlank()) {
                    "已设置 RELEASE_STORE_FILE，但 RELEASE_STORE_PASSWORD / RELEASE_KEY_ALIAS / RELEASE_KEY_PASSWORD 不完整"
                }
                storeFile = file(releaseStorePath)
                storePassword = storePasswordValue
                keyAlias = aliasValue
                keyPassword = keyPasswordValue
            }
        }
    }

    buildTypes {
        release {
            // 未提供签名环境时仍可生成本地未签名包用于检查，但发布流水线会拒绝缺少密钥的构建。
            if (releaseStorePath != null) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    androidResources {
        noCompress += "onnx"
    }

    packaging {
        jniLibs {
            // 仅保留 64 位 ARM64 原生库，同时消除 sherpa-onnx 与 onnxruntime-android 在未打包架构 x86 下的同名冲突。
            excludes += setOf("lib/x86/**", "lib/x86_64/**", "lib/armeabi-v7a/**")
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
    testImplementation("junit:junit:4.13.2")
    // Android 单元测试运行在 JVM 上，显式提供 org.json 的真实实现，避免官方事件解析测试只跑桩代码。
    testImplementation("org.json:json:20231013")
    implementation(project(":core-media"))
    implementation(project(":feature-call"))
    implementation(project(":feature-wakeup"))
    implementation(project(":feature-root"))

    // 本地 sherpa-onnx 安卓预编译 AAR（放入 android/app/libs/sherpa-onnx.aar）
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.aar"))))

    // 微软官方开源 ONNX Runtime Android 原生加速引擎（MIT 许可），用于端侧离线 PP-OCRv5 文字补盲推理
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")

    // Meta 官方 Muse Gadget SDK 安卓 Kotlin 实现（含 Noise XX、BLE 配对、原生双向 Opus 实时语音、H.264 视频通话、形象同步、音效与离线唤醒）
    implementation("com.github.nuitsjp.muse-gadget-android:media-rtc:v0.5.1")
    implementation("com.github.nuitsjp.muse-gadget-android:wakeword:v0.5.1")

    // 可选：Shizuku 官方免 Root ADB 引擎通道（MIT 许可，未安装 Shizuku 时自动平滑降级）
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")

    implementation(platform("androidx.compose:compose-bom:2024.10.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
}

tasks.withType<org.gradle.api.tasks.testing.Test>().configureEach {
    // 单元测试直接核对仓库内的工具手册，防止文档与 App 目录定义漂移。
    systemProperty("nexus.repoRoot", rootProject.projectDir.parentFile.absolutePath)
}
