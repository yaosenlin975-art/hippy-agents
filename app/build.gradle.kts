import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.lin.hippyagent"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.lin.hippyagent"
        minSdk = 26
        targetSdk = 34

        // 自动版本号：基于打包时间，每次构建强制重新计算
        // versionCode: 26000000 + 从2026-01-01起的分钟数（确保大于旧格式 yyMMddHH 且不溢出Int）
        // versionName: 大版本.小版本.时间戳 格式（如 1.0.2604291053）
        val now = Date()
        val cal = Calendar.getInstance()
        cal.set(2026, 0, 1, 0, 0, 0)
        cal.set(Calendar.MILLISECOND, 0)
        val baseMinutes = cal.timeInMillis / 60_000
        versionCode = 26_000_000 + (now.time / 60_000 - baseMinutes).toInt()
        versionName = "0.1.${SimpleDateFormat("yyMMddHHmm").format(now)}"
        // 将版本名写入 BuildConfig 确保应用内可读取最新值
        buildConfigField("String", "VERSION_NAME", "\"$versionName\"")

        ndk {
            abiFilters += listOf("arm64-v8a")
        }

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        jniLibs {
            // moonshine-voice 和 onnxruntime-android 都打包了 libonnxruntime.so，保留显式依赖的版本
            useLegacyPackaging = true
            pickFirsts += "lib/arm64-v8a/libonnxruntime.so"
        }
    }

    signingConfigs {
        create("release") {
            // 签名口令不进源码：优先环境变量，其次 local.properties / gradle.properties（两者均已忽略入库）
            val signingProps = Properties().apply {
                listOf(rootProject.file("local.properties"), rootProject.file("gradle.properties"))
                    .filter { it.exists() }
                    .forEach { file -> file.inputStream().use { input -> this.load(input) } }
            }
            fun signingValue(envKey: String, propKey: String, fallback: String? = null): String? =
                System.getenv(envKey) ?: signingProps.getProperty(propKey) ?: fallback

            val storePath = signingValue("HIPPY_RELEASE_STORE_FILE", "RELEASE_STORE_FILE") ?: "app/release-key.jks"
            storeFile = rootProject.file(storePath)
            storePassword = signingValue("HIPPY_RELEASE_STORE_PASSWORD", "RELEASE_STORE_PASSWORD")
            keyAlias = signingValue("HIPPY_RELEASE_KEY_ALIAS", "RELEASE_KEY_ALIAS")
            keyPassword = signingValue("HIPPY_RELEASE_KEY_PASSWORD", "RELEASE_KEY_PASSWORD")
        }
    }

    buildTypes {
        all {
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        release {
            signingConfig = signingConfigs.getByName("release")
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            isShrinkResources = true
        }
        debug {
            isMinifyEnabled = false
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

/**
 * Release 打包前置检查：keystore 或口令缺失时给出明确报错，
 * 而不是在 packageRelease 阶段抛出难以定位的签名异常。
 */
gradle.taskGraph.whenReady {
    val releaseTasks = setOf(
        "assembleRelease", "bundleRelease", "packageRelease", "signReleaseBundle",
        "assembleReleaseUnitTest", "minifyReleaseWithR8"
    )
    if (allTasks.none { it.name in releaseTasks }) return@whenReady

    val release = android.signingConfigs.getByName("release")
    val problems = mutableListOf<String>()
    val keyFile = release.storeFile
    if (keyFile == null || !keyFile.exists()) {
        problems += "keystore 不存在：${keyFile?.absolutePath ?: "未配置 storeFile"}"
    }
    if (release.storePassword.isNullOrBlank()) problems += "storePassword 未配置"
    if (release.keyAlias.isNullOrBlank()) problems += "keyAlias 未配置"
    if (release.keyPassword.isNullOrBlank()) problems += "keyPassword 未配置"

    if (problems.isNotEmpty()) {
        throw GradleException(
            buildString {
                appendLine("Release 签名配置不完整，已中止打包：")
                problems.forEach { appendLine(" - $it") }
                appendLine("请在 local.properties、gradle.properties 或环境变量中提供：")
                appendLine("  RELEASE_STORE_FILE / HIPPY_RELEASE_STORE_FILE（相对仓库根，默认 app/release-key.jks）")
                appendLine("  RELEASE_STORE_PASSWORD / HIPPY_RELEASE_STORE_PASSWORD")
                appendLine("  RELEASE_KEY_ALIAS / HIPPY_RELEASE_KEY_ALIAS")
                appendLine("  RELEASE_KEY_PASSWORD / HIPPY_RELEASE_KEY_PASSWORD")
                append("keystore 文件本身不入库，需要单独放置。")
            }
        )
    }
}

dependencies {
    // AndroidX Core
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0")
    implementation("androidx.lifecycle:lifecycle-process:2.7.0")
    implementation("androidx.activity:activity-compose:1.8.2")

    // Compose
    implementation(platform("androidx.compose:compose-bom:2024.02.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")

    // Navigation
    implementation("androidx.navigation:navigation-compose:2.7.7")

    // ViewModel
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.7.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.7.0")

    // DataStore
    implementation("androidx.datastore:datastore-preferences:1.0.0")

    // Biometric
    implementation("androidx.biometric:biometric:1.1.0")

    // Room
    implementation("androidx.room:room-runtime:2.7.2")
    implementation("androidx.room:room-ktx:2.7.2")
    ksp("androidx.room:room-compiler:2.7.2")

    // Chinese Segmentation
    implementation("com.huaban:jieba-analysis:1.0.2")

    // OkHttp
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.okhttp3:okhttp-sse:4.12.0")

    // Jsoup (HTML parsing for skillhub.cn provider)
    implementation("org.jsoup:jsoup:1.17.2")

    // ZXing (QR code generation)
    implementation("com.google.zxing:core:3.5.3")

    // NanoHTTPD
    implementation("org.nanohttpd:nanohttpd:2.3.1")

    // Serialization
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.2")

    // Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.0")

    // Koin DI
    implementation("io.insert-koin:koin-android:3.5.3")
    implementation("io.insert-koin:koin-androidx-compose:3.5.3")

    // Logging
    implementation("com.jakewharton.timber:timber:5.0.1")

    // Compose Markdown
    implementation("com.github.jeziellago:compose-markdown:0.7.1")

    // Coil (图片加载)
    implementation("io.coil-kt:coil-compose:2.5.0")

    // CameraX（相机预览与帧分析，相机感知链路）
    implementation("androidx.camera:camera-core:1.3.4")
    implementation("androidx.camera:camera-camera2:1.3.4")
    implementation("androidx.camera:camera-lifecycle:1.3.4")
    implementation("androidx.camera:camera-view:1.3.4")

    // Apache Commons Compress (for tar.gz extraction)
    implementation("org.apache.commons:commons-compress:1.26.0")
    implementation("org.tukaani:xz:1.9")

    // Google Play Services Location
    implementation("com.google.android.gms:play-services-location:21.1.0")

    // Security (EncryptedSharedPreferences)
    implementation("androidx.security:security-crypto:1.1.0-alpha06")

    // DocumentFile (SAF)
    implementation("androidx.documentfile:documentfile:1.0.1")

    // WorkManager
    implementation("androidx.work:work-runtime-ktx:2.9.0")

    // Moonshine Voice SDK (STT - 离线语音转文字)
    // SDK minSdk=35, 使用反射调用 + 运行时 API level 检查兼容低版本设备
    // 排除 moonshine 自带的 onnxruntime（使用下方独立 onnxruntime 版本避免冲突）
    implementation("ai.moonshine:moonshine-voice:0.0.59") {
        exclude(group = "com.microsoft.onnxruntime", module = "onnxruntime-android")
    }

    // ONNX Runtime (YOLO UI detection)
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.21.0")

    // LiteRT-LM (端侧模型推理)
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.12.0")

    // Shizuku SDK（可选能力增强层：非 root 设备执行 dumpsys/am start/pm/settings）
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")

    // Testing
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.0")
    testImplementation("io.mockk:mockk:1.13.9")
    testImplementation("org.json:json:20231013")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-tooling")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}

