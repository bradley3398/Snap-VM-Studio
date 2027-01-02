import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy
import java.security.KeyStore
import java.security.MessageDigest
import java.util.Base64
import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.secrets)
  alias(libs.plugins.google.services)
}

android {
  namespace = "com.ruralerides.snapvm"
  compileSdk { version = release(36) { minorApiLevel = 1 } }

  defaultConfig {
    applicationId = "com.aistudio.snapvmstudio.kxmpzq"
    minSdk = 24
    targetSdk = 28
    versionCode = 79
    versionName = "79.0.0"

    val ciEmulatorUiTest = providers.gradleProperty("snapvmCiEmulatorUiTest").orNull
      ?.equals("true", ignoreCase = true) == true
    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    ndk {
      if (ciEmulatorUiTest) {
        abiFilters += "x86_64"
      } else {
        abiFilters += "arm64-v8a"
      }
    }

    val pinnedFingerprintFile = project.layout.projectDirectory.file("signing-fingerprint.txt").asFile
    val pinnedTokenShort = if (pinnedFingerprintFile.isFile) {
      pinnedFingerprintFile.readText().trim().replace(":", "").uppercase().take(12)
    } else {
      "UNPINNED"
    }
    buildConfigField("String", "SIGNING_TOKEN_SHORT", "\"$pinnedTokenShort\"")

    val optionalLocalProps = Properties().apply {
      val localFile = rootProject.file("local.properties")
      if (localFile.isFile) {
        localFile.inputStream().use { load(it) }
      }
      val dotEnvFile = rootProject.file(".env")
      if (dotEnvFile.isFile) {
        dotEnvFile.inputStream().use { load(it) }
      }
    }
    fun resolveSnappySecret(vararg keys: String): String {
      val candidates = keys.mapNotNull { k ->
        val raw = System.getenv(k)?.trim().orEmpty()
          .ifEmpty { optionalLocalProps.getProperty(k, "").trim() }
        raw.takeIf { it.isNotEmpty() }
      }
      val preferred = candidates.firstOrNull { it.startsWith("AIza") } ?: candidates.firstOrNull() ?: return ""
      return preferred.replace("\r", "").replace("\n", "").replace("\\", "\\\\").replace("\"", "\\\"")
    }
    buildConfigField("String", "SNAPPY_API_KEY", "\"${resolveSnappySecret("SNAPPY_API_KEY", "GEMINI_API_KEY", "GOOGLE_API_KEY", "GOOGLE_CLOUD_API_KEY")}\"")
    buildConfigField("String", "SNAPPY_API_KEY_BACKUP", "\"${resolveSnappySecret("GEMINI_API_KEY", "SNAPPY_API_KEY_BACKUP", "GEMINI_API_KEY_BACKUP", "GOOGLE_API_KEY")}\"")
    buildConfigField("String", "SNAPPY_API_KEY_TERTIARY", "\"${resolveSnappySecret("GOOGLE_API_KEY", "SNAPPY_API_KEY_TERTIARY", "GEMINI_API_KEY_TERTIARY")}\"")
    val snapAiRawKey = System.getenv("GEMINI_API_KEY")?.trim().orEmpty()
    val snapAiMaskedHex = if (snapAiRawKey.isNotEmpty()) {
      snapAiRawKey.toByteArray(Charsets.UTF_8).joinToString("") { b -> "%02x".format((b.toInt() and 0xFF) xor 0x5A) }
    } else ""
    buildConfigField("String", "SNAPAI_GEMINI_MASKED", "\"$snapAiMaskedHex\"")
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
  }
  val sdkRootDir = System.getenv("ANDROID_SDK_ROOT")?.let(::File)
    ?: System.getenv("ANDROID_HOME")?.let(::File)
  val hasLocalNdkAndCmake = sdkRootDir != null &&
    File(sdkRootDir, "ndk").listFiles()?.any { it.isDirectory } == true &&
    File(sdkRootDir, "cmake").listFiles()?.any { it.isDirectory } == true
  if (hasLocalNdkAndCmake) {
    externalNativeBuild {
      cmake {
        path = file("src/main/cpp/CMakeLists.txt")
        version = "3.22.1"
      }
    }
  }
  androidResources {
    noCompress += listOf("zbin")
  }
  lint {
    checkReleaseBuilds = false
    abortOnError = false
    disable += "ExpiredTargetSdkVersion"
  }
  val ciEmulatorUiTestForSources = providers.gradleProperty("snapvmCiEmulatorUiTest").orNull
    ?.equals("true", ignoreCase = true) == true
  if (ciEmulatorUiTestForSources) {
    sourceSets {
      getByName("main").jniLibs.directories.clear()
      getByName("androidTest").jniLibs.directories.clear()
    }
  }
  packaging {
    jniLibs {
      // Required so Android extracts libqemu-system-*.so into nativeLibraryDir for ProcessBuilder execve();
      // all 136 bundled arm64-v8a .so ELF LOAD segments are 16 KB (0x4000) aligned for Android 15+/16+ compliance.
      useLegacyPackaging = true
      keepDebugSymbols += "**/*.so"
    }
  }
  testOptions {
    unitTests {
      isIncludeAndroidResources = true
      all { testTask ->
        testTask.maxHeapSize = "1536m"
        testTask.jvmArgs("-XX:+UseG1GC")
        testTask.systemProperty(
          "robolectric.dependency.repo.url",
          "https://maven-central.storage-download.googleapis.com/maven2"
        )
      }
    }
  }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}

// Configure the Secrets Gradle Plugin to use .env and .env.example files
// to match the convention used in Web projects.
secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
  ignoreList.add("FIREBASE_APPCHECK_DEBUG_TOKEN")
}

googleServices { missingGoogleServicesStrategy = MissingGoogleServicesStrategy.WARN }

// Some unused dependencies are commented out below instead of being removed.
// This makes it easy to add them back in the future if needed.
dependencies {
  implementation(platform(libs.androidx.compose.bom))
  // implementation(platform(libs.firebase.bom))
  // implementation(libs.accompanist.permissions)
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.camera.camera2)
  implementation(libs.androidx.camera.core)
  implementation(libs.androidx.camera.lifecycle)
  // implementation(libs.androidx.camera.view)
  implementation(libs.androidx.biometric)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material.icons.extended)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  // implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.core.splashscreen)
  // implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.glance.appwidget)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  // implementation(libs.androidx.navigation.compose)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  implementation(libs.androidx.work.runtime.ktx)
  implementation(libs.mlkit.text.recognition)
  implementation(libs.zxing.core)
  // implementation(libs.coil.compose)
  // implementation(libs.converter.moshi)
  // implementation(libs.firebase.ai)
  // Uncomment to use Firestore:
  // implementation(libs.firebase.firestore)

  // Uncomment ALL FOUR of the following dependencies together to use Firebase Auth and Google
  // Sign-In via Credential Manager:
  // implementation(libs.firebase.auth)
  // implementation(libs.androidx.credentials)
  // implementation(libs.androidx.credentials.play.services)
  // implementation(libs.googleid)
  // implementation(libs.firebase.appcheck.recaptcha)
  // implementation(libs.firebase.appcheck.debug)
  implementation(libs.kotlinx.coroutines.android)
  implementation(libs.kotlinx.coroutines.core)
  // implementation(libs.logging.interceptor)
  // implementation(libs.moshi.kotlin)
  implementation(libs.okhttp)
  implementation(libs.tukaani.xz)
  implementation(libs.commons.compress)
  implementation("com.github.luben:zstd-jni:${libs.versions.zstdJni.get()}@aar")
  // implementation(libs.play.services.location)
  // implementation(libs.retrofit)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.robolectric)
  testImplementation(libs.zstd.jni)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  // Unused in androidTest; shipping it pulls in legacy UiAutomatorInstrumentationTestRunner -> android.test.InstrumentationTestRunner
  // androidTestImplementation(libs.androidx.uiautomator)
  // debugImplementation(libs.androidx.compose.ui.test.manifest)
  // debugImplementation(libs.androidx.compose.ui.tooling)
  "ksp"(libs.androidx.room.compiler)
  // "ksp"(libs.moshi.kotlin.codegen)
}

tasks.register<Exec>("verify16KbAlignment") {
  group = "verification"
  description = "Inspects all arm64-v8a .so binaries for 16 KB (0x4000) ELF LOAD segment alignment."
  workingDir = rootDir
  commandLine("bash", "${rootDir}/scripts/check_16kb_alignment.sh")
}

tasks.register<Exec>("verifyJniLibsDeps") {
  group = "verification"
  description = "Asserts 100% 16 KB ELF alignment and 0 unresolved DT_NEEDED deps across jniLibs/arm64-v8a."
  workingDir = rootDir
  commandLine("python3", "${rootDir}/scripts/verify_jnilibs_deps.py")
}

tasks.register("printSnapVmKeystoreFingerprint") {
  group = "verification"
  description = "Prints the persistent app/snapvm-dev.jks signing certificate SHA-256 fingerprint."
  val ksFile = layout.projectDirectory.file("snapvm-dev.jks").asFile
  doLast {
    if (ksFile.isFile) {
      val ks = KeyStore.getInstance(KeyStore.getDefaultType())
      ksFile.inputStream().use { input -> ks.load(input, "snapvm123".toCharArray()) }
      val cert = ks.getCertificate("snapvm")
      if (cert != null) {
        val digest = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
        val sha256 = digest.joinToString(":") { b -> "%02X".format(b) }
        logger.lifecycle("[SNAPVM-SIGNING] snapvm-dev.jks SHA-256: $sha256")
      }
    }
  }
}

tasks.register("verifyPermanentSigningKey") {
  group = "verification"
  description = "Verifies that the persistent signing keystore matches app/signing-fingerprint.txt."
  val snapVmKs = layout.projectDirectory.file("snapvm-dev.jks").asFile
  val snapVmKsB64 = layout.projectDirectory.file("snapvm-dev.jks.b64").asFile
  val appDebugKsB64 = layout.projectDirectory.file("debug.keystore.base64").asFile
  val debugKs = rootProject.layout.projectDirectory.file("debug.keystore").asFile
  val debugKsB64 = rootProject.layout.projectDirectory.file("debug.keystore.base64").asFile
  val fingerprintFile = layout.projectDirectory.file("signing-fingerprint.txt").asFile
  val isCiEnv = System.getenv("CI")?.equals("true", ignoreCase = true) == true
  val ciKeystorePath = System.getenv("KEYSTORE_PATH").orEmpty().trim()
  val ciStorePassword = System.getenv("STORE_PASSWORD").orEmpty()
  doLast {
    fun readSha256(bytes: ByteArray, password: String, alias: String, label: String): String {
      val ks = KeyStore.getInstance(KeyStore.getDefaultType())
      bytes.inputStream().use { input -> ks.load(input, password.toCharArray()) }
      val cert = ks.getCertificate(alias)
        ?: throw GradleException("Keystore $label does not contain expected alias '$alias'.")
      val digest = MessageDigest.getInstance("SHA-256").digest(cert.encoded)
      return digest.joinToString(":") { b -> "%02X".format(b) }
    }

    val expected = if (fingerprintFile.isFile) fingerprintFile.readText().trim().uppercase() else ""
    val pinnedDebugB64Source = when {
      debugKsB64.isFile && debugKsB64.length() > 500L -> debugKsB64
      appDebugKsB64.isFile && appDebugKsB64.length() > 500L -> appDebugKsB64
      else -> null
    }

    if (pinnedDebugB64Source != null) {
      val decoded = Base64.getMimeDecoder().decode(pinnedDebugB64Source.readText().trim())
      val diskSha: String? = if (debugKs.isFile && debugKs.length() > 500L) {
        runCatching { readSha256(debugKs.readBytes(), "android", "androiddebugkey", "debug.keystore") }.getOrNull()
      } else null
      if (diskSha == null || (expected.isNotEmpty() && diskSha.uppercase() != expected)) {
        debugKs.writeBytes(decoded)
        logger.lifecycle("[SNAPVM-SIGNING] Restored permanent debug.keystore from ${pinnedDebugB64Source.name}")
      }
    }
    if (snapVmKsB64.isFile && (!snapVmKs.isFile || snapVmKs.length() < 500L)) {
      val decoded = Base64.getMimeDecoder().decode(snapVmKsB64.readText().trim())
      snapVmKs.writeBytes(decoded)
    }

    val foundFingerprints = mutableListOf<Pair<String, String>>()
    if (debugKs.isFile && debugKs.length() > 500L) {
      runCatching { readSha256(debugKs.readBytes(), "android", "androiddebugkey", "${debugKs.name} (alias=androiddebugkey)") }
        .onSuccess { sha -> foundFingerprints += "${debugKs.name} (alias=androiddebugkey)" to sha }
    }
    if (pinnedDebugB64Source != null) {
      runCatching {
        val decoded = Base64.getMimeDecoder().decode(pinnedDebugB64Source.readText().trim())
        readSha256(decoded, "android", "androiddebugkey", "${pinnedDebugB64Source.name} (alias=androiddebugkey)")
      }.onSuccess { sha -> foundFingerprints += "${pinnedDebugB64Source.name} (alias=androiddebugkey)" to sha }
    }
    if (snapVmKs.isFile && snapVmKs.length() > 500L) {
      runCatching { readSha256(snapVmKs.readBytes(), "snapvm123", "snapvm", "${snapVmKs.name} (alias=snapvm)") }
        .onSuccess { sha -> foundFingerprints += "${snapVmKs.name} (alias=snapvm)" to sha }
    }
    val hasExplicitCiUploadKeystore = isCiEnv && ciKeystorePath.isNotEmpty() && ciStorePassword.isNotEmpty()
    if (hasExplicitCiUploadKeystore) {
      val uploadKs = File(ciKeystorePath)
      if (uploadKs.isFile && uploadKs.length() > 500L) {
        runCatching { readSha256(uploadKs.readBytes(), ciStorePassword, "upload", "${uploadKs.name} (alias=upload)") }
          .onSuccess { sha -> foundFingerprints += "${uploadKs.name} (alias=upload)" to sha }
      }
    }

    if (foundFingerprints.isEmpty()) {
      throw GradleException("Persistent signing keystore not found (expected debug.keystore, debug.keystore.base64, app/debug.keystore.base64, or app/snapvm-dev.jks).")
    }

    if (expected.isNotEmpty()) {
      val exactMatch = foundFingerprints.firstOrNull { (_, sha) -> sha.uppercase() == expected }
      val uploadOverride = if (hasExplicitCiUploadKeystore) {
        foundFingerprints.firstOrNull { (lbl, _) -> lbl.contains("alias=upload") }
      } else null
      if (exactMatch != null) {
        logger.lifecycle("[SNAPVM-SIGNING] Verified permanent signing key ${exactMatch.first} SHA-256: ${exactMatch.second}")
      } else if (uploadOverride != null) {
        logger.lifecycle(
          "[SNAPVM-SIGNING] CI Play upload keystore active (${uploadOverride.first} SHA-256: ${uploadOverride.second}). " +
            "Debug permanent fingerprint remains $expected."
        )
      } else {
        throw GradleException(
          "Signing certificate mismatch! Expected pinned permanent fingerprint $expected (app/signing-fingerprint.txt) " +
            "for seamless install-over-old upgrades, but found: " +
            foundFingerprints.joinToString("; ") { (lbl, sha) -> "$lbl -> $sha" }
        )
      }
    } else {
      val first = foundFingerprints.first()
      logger.lifecycle("[SNAPVM-SIGNING] Verified signing key ${first.first} SHA-256: ${first.second}")
    }
  }
}

val ciEmulatorUiTestEnabled = providers.gradleProperty("snapvmCiEmulatorUiTest").orNull
  ?.equals("true", ignoreCase = true) == true

tasks.matching { it.name in setOf("preBuild", "assembleDebug", "assembleRelease") }.configureEach {
  dependsOn("verifyPermanentSigningKey")
  if (!ciEmulatorUiTestEnabled) {
    dependsOn("verify16KbAlignment", "verifyJniLibsDeps")
  }
}

tasks.matching { it.name == "assembleDebug" }.configureEach {
  finalizedBy("printSnapVmKeystoreFingerprint")
}

