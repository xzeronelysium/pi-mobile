import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.kotlin.android)
}

val releaseKeystore = providers.environmentVariable("ANDROID_KEYSTORE_FILE").orNull
val releaseStorePassword = providers.environmentVariable("ANDROID_KEYSTORE_PASSWORD").orNull
val releaseKeyAlias = providers.environmentVariable("ANDROID_KEY_ALIAS").orNull
val releaseKeyPassword = providers.environmentVariable("ANDROID_KEY_PASSWORD").orNull
val hasReleaseSigning = listOf(releaseKeystore, releaseStorePassword, releaseKeyAlias, releaseKeyPassword)
  .all { !it.isNullOrBlank() }

android {
  namespace = "dev.pi.mobile"
  compileSdk = 36
  // A side-by-side dev build: `-PappIdSuffix=.dev` installs `dev.pi.mobile.dev` next to the
  // release-signed app, so the phone can be tested without uninstalling (and losing) real data.
  val appIdSuffix = providers.gradleProperty("appIdSuffix").orNull?.takeIf { it.isNotBlank() }

  defaultConfig {
    applicationId = "dev.pi.mobile"
    applicationIdSuffix = appIdSuffix
    minSdk = 24
    // Deliberately below compileSdk: the agent runs `MANAGE_EXTERNAL_STORAGE` real-path binds and
    // a shell, both of which Play-style scoped-storage enforcement at targetSdk 34+ takes away.
    targetSdk = 33
    versionCode = 3
    versionName = "1.2.0"
    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  }

  if (hasReleaseSigning) {
    signingConfigs {
      create("release") {
        storeFile = file(releaseKeystore!!)
        storePassword = releaseStorePassword
        keyAlias = releaseKeyAlias
        keyPassword = releaseKeyPassword
      }
    }
  }

  buildTypes {
    release {
      isMinifyEnabled = true
      isShrinkResources = true
      if (hasReleaseSigning) {
        signingConfig = signingConfigs.getByName("release")
      }
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
    }
  }

  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
  }

  buildFeatures {
    compose = true
  }

  // The agent's native browser engine is a real ELF executable, not a JNI library. Android only
  // allows an app to exec a file from its extracted native-library directory (app data dirs are
  // W^X), so these `.so` files must be extracted, not left inside the APK.
  packaging {
    resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    jniLibs { useLegacyPackaging = true }
  }
}

kotlin {
  compilerOptions {
    jvmTarget.set(JvmTarget.JVM_17)
  }
}

dependencies {
  val composeBom = platform(libs.androidx.compose.bom)
  implementation(composeBom)
  androidTestImplementation(composeBom)

  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.compose.foundation)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.runtime)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.lifecycle.runtime.ktx)

  testImplementation(libs.junit)
  // Pure-JVM org.json so unit tests can exercise JSONArray/JSONObject parsers off-device.
  testImplementation(libs.org.json)

  androidTestImplementation(libs.androidx.test.core)
  androidTestImplementation(libs.androidx.test.ext.junit)
  androidTestImplementation(libs.androidx.test.runner)
}

// One machine-checkable invariant instead of prose design docs: every visual value lives in
// theme/, and every shared component is defined once. Kotlin-only so it needs no external tooling.
tasks.register("checkDesign") {
  val sourceRoot = file("src/main/java/dev/pi/mobile")
  val projectRoot = rootProject.layout.projectDirectory.asFile
  inputs.dir(sourceRoot)
  doLast {
    // MarkdownContent.kt renders documents and keeps its own content measure: the one exemption.
    val valuePattern = Regex(
      """Color\(0x[0-9A-Fa-f]{6,8}\)|#[0-9A-Fa-f]{6}\b|(?<![0-9])[1-9][0-9]*\.(dp|sp)\b|FontWeight\.Bold|RoundedCornerShape\([1-9]|copy\(alpha""",
    )
    val sharedComponents = listOf(
      "PiScreenFrame", "PiSheetHandle", "PiLiveRule", "PiEmptyState", "PiInlineError",
      "PiRule", "PiLabel", "PiIconButton", "PiTextField", "PiDialog",
    )
    val offenders = mutableListOf<String>()
    sourceRoot.walkTopDown().filter { it.extension == "kt" }.forEach { source ->
      val relative = source.relativeTo(sourceRoot).invariantSeparatorsPath
      if (relative.startsWith("theme/") || source.name == "MarkdownContent.kt") return@forEach
      source.readLines().forEachIndexed { index, line ->
        val trimmed = line.trimStart()
        if (trimmed.startsWith("//") || trimmed.startsWith("*") || trimmed.startsWith("/*")) return@forEachIndexed
        if (valuePattern.containsMatchIn(line)) {
          offenders += "${source.relativeTo(projectRoot)}:${index + 1}: ${line.trim()}"
        }
      }
    }
    sharedComponents.forEach { name ->
      val occurrences = sourceRoot.walkTopDown().filter { it.extension == "kt" }
        .count { Regex("""fun $name\(""").containsMatchIn(it.readText()) }
      if (occurrences != 1) offenders += "$name defined $occurrences times (expected 1)"
    }
    if (offenders.isNotEmpty()) {
      throw GradleException("design check failed:\n${offenders.joinToString("\n")}")
    }
  }
}
tasks.matching { it.name == "check" }.configureEach { dependsOn("checkDesign") }
