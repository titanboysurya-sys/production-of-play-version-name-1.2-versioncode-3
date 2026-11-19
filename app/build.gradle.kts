import java.util.Base64

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.roborazzi)
  alias(libs.plugins.secrets)
}

if (file("google-services.json").exists()) {
  pluginManager.apply("com.google.gms.google-services")
  pluginManager.apply("com.google.firebase.crashlytics")
}

android {
  namespace = "com.ritvyom.yashoraReelgenerator"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  // Restores debug.keystore from debug.keystore.base64 if missing locally in Android Studio
  val debugKeystoreFile = file("${rootDir}/debug.keystore")
  val base64File = file("${rootDir}/debug.keystore.base64")
  if (!debugKeystoreFile.exists() && base64File.exists()) {
    try {
      val base64Text = base64File.readText().replace("\\s".toRegex(), "")
      val decodedBytes = Base64.getDecoder().decode(base64Text)
      debugKeystoreFile.writeBytes(decodedBytes)
      println("Decoded debug.keystore from debug.keystore.base64 successfully.")
    } catch (e: Exception) {
      println("Failed to automatically restore debug.keystore: ${e.message}")
    }
  }

  defaultConfig {
    applicationId = "com.ritvyom.yashoraReelgenerator"
    minSdk = 26
    targetSdk = 36
    versionCode = 3
    versionName = "1.2"

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

    val rawUnsplashAccess = (System.getenv("UNSPLASH_ACCESS_KEY") ?: "").substringBefore("\"").trim()
    val cleanUnsplashAccess = rawUnsplashAccess.ifEmpty { "your_unsplash_access_key_here" }
    buildConfigField("String", "UNSPLASH_ACCESS_KEY", "\"$cleanUnsplashAccess\"")

    val rawUnsplashSecret = (System.getenv("UNSPLASH_SECRET_KEY") ?: "").substringBefore("\"").trim()
    val cleanUnsplashSecret = rawUnsplashSecret.ifEmpty { "your_unsplash_secret_key_here" }
    buildConfigField("String", "UNSPLASH_SECRET_KEY", "\"$cleanUnsplashSecret\"")

    if (!file("google-services.json").exists()) {
      resValue("string", "com.google.firebase.crashlytics.mapping_file_id", "00000000000000000000000000000000")
      resValue("string", "com.crashlytics.android.build_id", "00000000000000000000000000000000")
    }
  }

  signingConfigs {
    create("release") {
      val keystorePath = System.getenv("KEYSTORE_PATH") ?: "${rootDir}/my-upload-key.jks"
      storeFile = file(keystorePath)
      storePassword = System.getenv("STORE_PASSWORD")
      keyAlias = "upload"
      keyPassword = System.getenv("KEY_PASSWORD")
    }
    create("debugConfig") {
      storeFile = file("${rootDir}/debug.keystore")
      storePassword = "android"
      keyAlias = "androiddebugkey"
      keyPassword = "android"
    }
  }

  buildTypes {
    release {
      isCrunchPngs = false
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      signingConfig = signingConfigs.getByName("release")
    }
    debug {
      if (debugKeystoreFile.exists()) {
        signingConfig = signingConfigs.getByName("debugConfig")
      } else {
        println("debug.keystore not found. Falling back to default built-in debug signing.")
      }
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures {
    compose = true
    buildConfig = true
    resValues = true
  }
  testOptions { unitTests { isIncludeAndroidResources = true } }
}

// Configure the Secrets Gradle Plugin to use .env and .env.example files
// to match the convention used in Web projects.
secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
  ignoreList.add("UNSPLASH_ACCESS_KEY")
  ignoreList.add("UNSPLASH_SECRET_KEY")
}

// Some unused dependencies are commented out below instead of being removed.
// This makes it easy to add them back in the future if needed.
dependencies {
  // Compose BOM & Core UI
  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.navigation.compose)

  // AndroidX Core & Architecture
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.security.crypto)

  // Coroutines
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)

  // Firebase Suite (BOM managed)
  implementation(platform(libs.firebase.bom))
  implementation(libs.firebase.auth)
  implementation(libs.firebase.firestore)
  implementation(libs.firebase.storage)
  implementation(libs.firebase.ai)
  implementation(libs.firebase.appcheck)
  implementation(libs.firebase.appcheck.playintegrity)
  implementation(libs.firebase.appcheck.recaptcha)
  implementation(libs.firebase.appcheck.debug)
  implementation(libs.firebase.crashlytics)

  // Google Play Services & Auth
  implementation(libs.play.services.auth)
  implementation(libs.google.play.services.ads)
  implementation(libs.play.review.ktx)

  // Meta Audience Network SDK & AdMob Mediation Adapter (Latest 6.22)
  implementation(libs.meta.audience.network)
  implementation(libs.google.ads.mediation.facebook)

  // Networking & Image Loading
  implementation(libs.retrofit)
  implementation(libs.okhttp)
  implementation(libs.logging.interceptor)
  implementation(libs.converter.moshi)
  implementation(libs.moshi.kotlin)
  implementation(libs.coil.compose)
  implementation(libs.lottie.compose)

  // Media3 & Audio/Video Processing (via Version Catalog)
  implementation(libs.androidx.media3.transformer)
  implementation(libs.androidx.media3.effect)
  implementation(libs.androidx.media3.common)
  implementation(libs.androidx.media3.exoplayer)
  implementation(libs.androidx.media3.ui)

  // QR Code & Barcode Tools (via Version Catalog)
  implementation(libs.zxing.core)

  // Room Database
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  "ksp"(libs.androidx.room.compiler)
  "ksp"(libs.moshi.kotlin.codegen)

  // Unit & Screenshot Testing
  testImplementation(libs.junit)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  testImplementation(libs.roborazzi)
  testImplementation(libs.roborazzi.compose)
  testImplementation(libs.roborazzi.junit.rule)

  // Instrumented Testing (Device/Emulator)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  androidTestImplementation(libs.androidx.core)
  androidTestImplementation(libs.androidx.espresso.core)

  // Debug & Tooling Tools
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
}

// Default video resource is present in src/main/res/raw/yashora_default_video.mp4

