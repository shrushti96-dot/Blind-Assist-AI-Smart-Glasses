plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.hilt.android)
  alias(libs.plugins.ksp)
}

import java.util.Properties
import java.io.FileInputStream

val localProperties = Properties()
val localPropertiesFile = rootProject.file("local.properties")
if (localPropertiesFile.exists()) {
    localProperties.load(FileInputStream(localPropertiesFile))
}
val sarvamApiKey = localProperties.getProperty("SARVAM_API_KEY") ?: ""
val sarvamProxyUrl = localProperties.getProperty("SARVAM_PROXY_URL") ?: ""
val sarvamProxyToken = localProperties.getProperty("SARVAM_PROXY_TOKEN") ?: ""
val geminiApiKey = localProperties.getProperty("GEMINI_API_KEY") ?: ""
val gitCommitShort = runCatching {
    val process = ProcessBuilder("git", "rev-parse", "--short", "HEAD")
        .directory(rootProject.projectDir)
        .redirectErrorStream(true)
        .start()
    process.inputStream.bufferedReader().readText().trim().takeIf {
        process.waitFor() == 0 && it.isNotBlank()
    }
}.getOrNull() ?: "unknown"


android {
    namespace = "com.example.blindassistcompanion"
    compileSdk = 36
    ndkVersion = "28.2.13676358"
    defaultConfig {
        applicationId = "com.example.blindassistcompanion"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"
        buildConfigField("String", "SARVAM_API_KEY", "\"$sarvamApiKey\"")
        buildConfigField("String", "SARVAM_PROXY_URL", "\"$sarvamProxyUrl\"")
        buildConfigField("String", "SARVAM_PROXY_TOKEN", "\"$sarvamProxyToken\"")
        buildConfigField("String", "GEMINI_API_KEY", "\"$geminiApiKey\"")
        buildConfigField("String", "BUILD_COMMIT", "\"$gitCommitShort\"")
        buildConfigField("String", "BUILD_STAGE", "\"Stage 3\"")
        ndk {
            abiFilters += "arm64-v8a"
        }
        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON",
                    "-DGGML_OPENMP=OFF",
                    "-DGGML_CCACHE=OFF"
                )
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.31.6"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
      compose = true
      aidl = false
      buildConfig = true
      shaders = false
    }

    androidResources {
      noCompress += listOf("tflite", "litertlm", "task")
    }
    packaging {
      jniLibs {
        useLegacyPackaging = false
      }
      resources {
        excludes += "/META-INF/{AL2.0,LGPL2.1}"
      }
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
  val composeBom = platform(libs.androidx.compose.bom)
  implementation(composeBom)
  androidTestImplementation(composeBom)

  // Core Android dependencies
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.activity.compose)

  // Arch Components
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)

  // Compose
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  // Tooling
  debugImplementation(libs.androidx.compose.ui.tooling)
  // Instrumented tests
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  debugImplementation(libs.androidx.compose.ui.test.manifest)

  // Local tests: jUnit, coroutines, Android runner
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)

  // Instrumented tests: jUnit rules and runners
  androidTestImplementation(libs.androidx.test.core)
  androidTestImplementation(libs.androidx.test.ext.junit)
  androidTestImplementation(libs.androidx.test.runner)
  androidTestImplementation(libs.androidx.test.espresso.core)

  // Navigation
  implementation(libs.androidx.navigation3.ui)
  implementation(libs.androidx.navigation3.runtime)
  implementation(libs.androidx.lifecycle.viewmodel.navigation3)

  // Hilt
  implementation(libs.hilt.android)
  ksp(libs.hilt.compiler)
  implementation(libs.androidx.hilt.navigation.compose)

  // Icons
  implementation(libs.androidx.compose.material.icons.extended)

  // CameraX
  implementation(libs.androidx.camera.core)
  implementation(libs.androidx.camera.camera2)
  implementation(libs.androidx.camera.lifecycle)
  implementation(libs.androidx.camera.view)

  // ML Kit Face Detection & Bundled Text Recognition v2 (Latin + Devanagari)
  implementation(libs.mlkit.face.detection)
  implementation(libs.mlkit.text.recognition)
  implementation(libs.mlkit.text.recognition.devanagari)

  // LiteRT (16KB page-size compatible runtime) & LiteRT-LM for Gemma multimodal inference
  implementation(libs.litert)
  implementation(libs.litert.api)
  implementation(libs.litert.support)
  implementation(libs.litertlm.android)

  // Gemini Generative AI
  implementation(libs.gemini.generativeai)

  // Room
  implementation(libs.room.runtime)
  ksp(libs.room.compiler)
  implementation(libs.room.ktx)

  // Location
  implementation("com.google.android.gms:play-services-location:21.0.1")
  implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.7.3")

  // Serialization
  implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.6.3")

  // Retrofit & Networking
  implementation(libs.retrofit)
  implementation(libs.okhttp)
  implementation(libs.okhttp.logging)
  implementation(libs.retrofit.kotlinx.serialization)
}

// litertlm-android:0.20.1 and litert-api:2.4.1 carry Kotlin 2.4.0 metadata;
// upgrade kotlin-metadata-jvm for annotation processors so Hilt 2.59.2 can inspect them.
configurations.configureEach {
    if (name.contains("Processor", ignoreCase = true) ||
        name.contains("ksp", ignoreCase = true) ||
        name.contains("hilt", ignoreCase = true)
    ) {
        resolutionStrategy.force("org.jetbrains.kotlin:kotlin-metadata-jvm:2.4.21")
    }
}
