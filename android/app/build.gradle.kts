import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.ksp)
}

// Your own settings live in recall.properties, which is not committed. See recall.properties.example.
val recall = Properties().apply {
  rootProject.file("recall.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

fun setting(name: String, default: String = ""): String = recall.getProperty(name, default).trim()

android {
  namespace = "com.rahulgorai.recall"
  compileSdk { version = release(37) { minorApiLevel = 2 } }

  defaultConfig {
    applicationId = "com.rahulgorai.recall"
    minSdk = 26
    targetSdk = 37
    versionCode = 1
    versionName = "1.0"
    ndk { abiFilters += "arm64-v8a" }
    // Firebase values only identify the project; they don't grant access to anything.
    listOf("FIREBASE_API_KEY", "FIREBASE_APP_ID", "FIREBASE_PROJECT_ID", "GOOGLE_WEB_CLIENT_ID").forEach {
      buildConfigField("String", it, "\"${setting(it)}\"")
    }
  }

  signingConfigs {
    create("personal") {
      val store = setting("KEYSTORE_FILE")
      if (store.isNotEmpty()) {
        storeFile = rootProject.file(store)
        storePassword = setting("KEYSTORE_PASSWORD")
        keyAlias = setting("KEY_ALIAS")
        keyPassword = setting("KEY_PASSWORD")
      }
    }
  }

  buildTypes {
    debug {
      applicationIdSuffix = ".dev"
      // 10.0.2.2 is this computer, as seen from the emulator.
      buildConfigField("String", "API_URL", "\"${setting("DEV_API_URL", "http://10.0.2.2:8080")}\"")
      buildConfigField("boolean", "DEV_AUTH", setting("DEV_AUTH", "true"))
    }
    release {
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      buildConfigField("String", "API_URL", "\"${setting("API_URL")}\"")
      buildConfigField("boolean", "DEV_AUTH", "false")
      signingConfig = signingConfigs.getByName(if (setting("KEYSTORE_FILE").isEmpty()) "debug" else "personal")
    }
    // Same optimisations as release, but talking to the local dev server: for checking smoothness.
    create("perf") {
      initWith(getByName("release"))
      applicationIdSuffix = ".perf"
      signingConfig = signingConfigs.getByName("debug")
      matchingFallbacks += "release"
      buildConfigField("String", "API_URL", "\"http://10.0.2.2:8080\"")
      buildConfigField("boolean", "DEV_AUTH", "true")
    }
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }
  buildFeatures {
    compose = true
    buildConfig = true
  }
  packaging {
    resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    jniLibs.useLegacyPackaging = true // the bundled downloader runs from extracted files
  }
}

dependencies {
  implementation(platform(libs.androidx.compose.bom))
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.splash)
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.navigation3.ui)
  implementation(libs.androidx.navigation3.runtime)
  implementation(libs.androidx.lifecycle.viewmodel.navigation3)

  implementation(libs.androidx.room.runtime)
  implementation(libs.androidx.room.ktx)
  ksp(libs.androidx.room.compiler)
  implementation(libs.androidx.work)
  implementation(libs.androidx.datastore)

  implementation(platform(libs.firebase.bom))
  implementation(libs.firebase.auth)
  implementation(libs.androidx.credentials)
  implementation(libs.androidx.credentials.play)
  implementation(libs.googleid)
  implementation(libs.coroutines.play)

  implementation(libs.okhttp)
  implementation(libs.serialization.json)
  implementation(libs.coil.compose)
  implementation(libs.coil.okhttp)
  implementation(libs.media3.exoplayer)
  implementation(libs.media3.ui)
  implementation(libs.ytdl.library)
  implementation(libs.ytdl.ffmpeg)

  testImplementation(libs.junit)
}
