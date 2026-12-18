import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("kotlin-parcelize")
}

val keystoreProps = Properties()
val keystorePropsFile = rootProject.file("key.properties")
if (keystorePropsFile.exists()) {
    keystorePropsFile.reader(Charsets.UTF_8).use { keystoreProps.load(it) }
}

android {
    namespace = "com.circlecopy.assistant"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.circlecopy.assistant"
        minSdk = 26
        // 使用 targetSdk 34 兼容 Android 8~16 全机型安装器，避免 targetSdk 35/36 强制 16KB ELF .so 拒装拦截
        targetSdk = 34
        versionCode = 121
        versionName = "1.2.1-ppocrv5"

        ndk {
            abiFilters += listOf("arm64-v8a", "x86_64")
        }
    }

    packaging {
        jniLibs {
            // 启用传统压缩打包（extractNativeLibs=true），大幅缩减 APK 体积并消除部分 ROM 安装 native 库校验失败
            useLegacyPackaging = true
        }
    }

    signingConfigs {
        create("release") {
            val storePath = (keystoreProps["storeFile"] as? String)?.takeIf { it.isNotBlank() }
            if (storePath != null) {
                storeFile = rootProject.file(storePath)
                storePassword = keystoreProps["storePassword"] as? String
                keyAlias = keystoreProps["keyAlias"] as? String
                keyPassword = keystoreProps["keyPassword"] as? String
            }
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            val releaseSign = signingConfigs.getByName("release")
            signingConfig = if (releaseSign.storeFile?.exists() == true) {
                releaseSign
            } else {
                signingConfigs.getByName("debug")
            }
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    androidResources {
        noCompress += listOf("onnx", "txt")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.2")

    val composeBom = platform("androidx.compose:compose-bom:2025.12.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3:1.4.0")
    implementation("androidx.compose.material:material-icons-extended")

    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    testImplementation("junit:junit:4.13.2")
    testImplementation("com.microsoft.onnxruntime:onnxruntime:1.14.0")
}
