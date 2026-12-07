import java.util.Base64


plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.secrets)
}

// The Secrets Gradle Plugin writes an invalid Java literal when a .env value is blank
// (public static final String X = ;), which fails compileDebugJavaWithJavac. So the Modulate
// fields are generated here instead, from the same .env / .env.example files, and the plugin
// is told to ignore those keys.
val envFiles = listOf(rootProject.file(".env"), rootProject.file(".env.example"))

fun envString(key: String): String {
  for (file in envFiles) {
    if (!file.exists()) continue
    for (raw in file.readLines()) {
      val line = raw.trim()
      if (line.isEmpty() || line.startsWith("#")) continue
      val eq = line.indexOf('=')
      if (eq <= 0) continue
      if (line.substring(0, eq).trim() == key) {
        val value = line.substring(eq + 1).trim()
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
      }
    }
  }
  return "\"\""
}

android {
  namespace = "com.example"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "com.aistudio.amanvoice.qrmxkp"
    minSdk = 24
    targetSdk = 36
    versionCode = 1
    versionName = "1.0"

    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

    buildConfigField("String", "MODULATE_API_KEY", envString("MODULATE_API_KEY"))
    buildConfigField("String", "MODULATE_PROXY_URL", envString("MODULATE_PROXY_URL"))
    buildConfigField("String", "MODULATE_PROXY_TOKEN", envString("MODULATE_PROXY_TOKEN"))
  }

  // Do not remove or modify these signingConfigs. They are necessary for building, installing,
  // and updating Android apps in AI Studio.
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
      isMinifyEnabled = false
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("release")
    }
    debug {
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      // AI Studio.
      signingConfig = signingConfigs.getByName("debugConfig")
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
  }
  buildFeatures {
    compose = true
    buildConfig = true
    aidl = true
  }
  testOptions { unitTests { isIncludeAndroidResources = true } }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
  packaging {
    jniLibs {
      useLegacyPackaging = false
    }
  }
}

// Configure the Secrets Gradle Plugin to use .env and .env.example files
// to match the convention used in Web projects.
secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
  // Generated above instead, so blank values are allowed.
  ignoreList.add("MODULATE_.*")
}


// Rebuilds antispoof.onnx from the committed base64 parts so local/Android Studio builds
// get the same model that CI bundles. Skipped when the .onnx already exists.
val decodeAntiSpoofModel by tasks.registering {
  val modelsDir = layout.projectDirectory.dir("src/main/assets/models")
  doLast {
    val dir = modelsDir.asFile
    val out = File(dir, "antispoof.onnx")
    if (out.exists() && out.length() > 1024L) return@doLast
    val parts = dir.listFiles { f -> f.name.matches(Regex("onnxpart_\\d+\\.b64")) }
      ?.sortedBy { it.name.removePrefix("onnxpart_").removeSuffix(".b64").toInt() }
      .orEmpty()
    if (parts.isEmpty()) {
      logger.warn("antispoof.onnx missing and no onnxpart_*.b64 found: on-device anti-spoof disabled")
      return@doLast
    }
    val b64 = parts.joinToString("") { it.readText().filterNot(Char::isWhitespace) }
    out.writeBytes(Base64.getDecoder().decode(b64))
    logger.lifecycle("Decoded antispoof.onnx (${out.length()} bytes)")
  }
}
tasks.matching { it.name == "preBuild" }.configureEach { dependsOn(decodeAntiSpoofModel) }

// Some unused dependencies are commented out below instead of being removed.
// This makes it easy to add them back in the future if needed.
dependencies {
  implementation(platform(libs.androidx.compose.bom))
  // implementation(libs.accompanist.permissions)
  implementation(libs.androidx.activity.compose)
  // implementation(libs.androidx.camera.camera2)
  // implementation(libs.androidx.camera.core)
  // implementation(libs.androidx.camera.lifecycle)
  // implementation(libs.androidx.camera.view)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.graphics.path)
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.navigation.compose)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  // implementation(libs.coil.compose)
  // implementation(libs.converter.moshi)
  // Uncomment to use Firestore:

  // Sign-In via Credential Manager:
  // implementation(libs.androidx.credentials)
  // implementation(libs.androidx.credentials.play.services)
  // implementation(libs.googleid)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  // implementation(libs.logging.interceptor)
  // implementation(libs.moshi.kotlin)
  implementation(libs.okhttp)
  implementation("dev.rikka.shizuku:api:13.1.5")
  implementation("dev.rikka.shizuku:provider:13.1.5")
  implementation(libs.onnxruntime.android)
  // implementation(libs.play.services.location)
  // implementation(libs.retrofit)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  "ksp"(libs.androidx.room.compiler)
  // "ksp"(libs.moshi.kotlin.codegen)
}
