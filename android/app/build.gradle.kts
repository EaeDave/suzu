import java.util.Properties

plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.compose.compiler)
  alias(libs.plugins.ksp)
  alias(libs.plugins.room)
}

// The release key stays out of the repository: a properties file (storeFile,
// storePassword, keyAlias, keyPassword) at $SUZU_KEYSTORE, else
// android/keystore.properties (gitignored). Without it a release build comes
// out unsigned. The env path exists because the repo is a live Omarchy plugin
// folder, whose validation refuses symlinks.
val keystoreFile = System.getenv("SUZU_KEYSTORE")?.let(::file) ?: rootProject.file("keystore.properties")
val keystore = Properties().apply { if (keystoreFile.exists()) keystoreFile.inputStream().use(::load) }

android {
  namespace = "xyz.eaedave.suzu"
  compileSdk = 36
  defaultConfig {
    applicationId = "xyz.eaedave.suzu"
    minSdk = 31
    targetSdk = 36
    versionCode = 11
    versionName = "0.1.10"
  }

  signingConfigs {
    if (keystoreFile.exists()) {
      create("release") {
        storeFile = file(keystore.getProperty("storeFile"))
        storePassword = keystore.getProperty("storePassword")
        keyAlias = keystore.getProperty("keyAlias")
        keyPassword = keystore.getProperty("keyPassword")
      }
    }
  }

  buildTypes {
    release {
      isMinifyEnabled = false
      signingConfig = signingConfigs.findByName("release")
    }
  }
  compileOptions {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
  }
  buildFeatures {
    compose = true
  }
  testOptions {
    unitTests.isIncludeAndroidResources = true
  }
  packaging {
    resources {
      excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
  }
}

kotlin {
  jvmToolchain(21)
}

// Room writes each schema version here, so a later migration can be tested
// against the exact old one.
room {
  schemaDirectory("$projectDir/schemas")
}

// The plugin's sounds (sounds/*.wav) are the app's too: copied in at build,
// never kept twice, so a sound changed there changes on the phone as well.
// Resource names take no dash: wont-do.wav becomes R.raw.wont_do.
abstract class CopySounds : DefaultTask() {
  @get:InputDirectory abstract val sounds: DirectoryProperty
  @get:OutputDirectory abstract val res: DirectoryProperty

  @TaskAction
  fun copy() {
    val raw = res.get().dir("raw").asFile.apply { deleteRecursively(); mkdirs() }
    sounds.get().asFile.listFiles { f -> f.extension == "wav" }!!.forEach { it.copyTo(raw.resolve(it.name.replace('-', '_'))) }
  }
}

val copySounds = tasks.register<CopySounds>("copySounds") {
  sounds.set(rootProject.layout.projectDirectory.dir("../sounds"))
}

// The holiday rules (holidays/br.json) are the plugin's too, copied in the same way.
abstract class CopyHolidays : DefaultTask() {
  @get:InputFile abstract val rules: RegularFileProperty
  @get:OutputDirectory abstract val assets: DirectoryProperty

  @TaskAction
  fun copy() {
    val dir = assets.get().asFile.apply { deleteRecursively(); mkdirs() }
    rules.get().asFile.copyTo(dir.resolve("br.json"))
  }
}

val copyHolidays = tasks.register<CopyHolidays>("copyHolidays") {
  rules.set(rootProject.layout.projectDirectory.file("../holidays/br.json"))
}

androidComponents {
  onVariants { variant ->
    variant.sources.res?.addGeneratedSourceDirectory(copySounds, CopySounds::res)
    variant.sources.assets?.addGeneratedSourceDirectory(copyHolidays, CopyHolidays::assets)
  }
}

tasks.withType<Test>().configureEach {
  // The sync tests talk to a real server: android/test/run.sh starts one and
  // passes its address; without it they are skipped.
  listOf("SUZU_TEST_URL", "SUZU_TEST_TOKEN").forEach { name ->
    System.getenv(name)?.let { environment(name, it) }
  }
}

dependencies {
  val composeBom = platform(libs.androidx.compose.bom)
  implementation(composeBom)

  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.activity.compose)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.foundation)
  implementation(libs.androidx.compose.ui.tooling.preview)
  debugImplementation(libs.androidx.compose.ui.tooling)

  implementation(libs.androidx.room.runtime)
  ksp(libs.androidx.room.compiler)
  implementation(libs.androidx.work.runtime)
  implementation(libs.androidx.glance.appwidget)
  implementation(platform(libs.firebase.bom))
  implementation(libs.firebase.messaging)
  implementation(libs.kotlinx.serialization.json)

  testImplementation(libs.junit)
  testImplementation(libs.robolectric)
  testImplementation(libs.androidx.test.core)
  testImplementation(libs.androidx.glance.appwidget.testing)
  testImplementation(libs.androidx.compose.ui.test.junit4)
}
