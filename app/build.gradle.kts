import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy
import java.io.StringReader
import java.util.Properties


fun parsePropertiesText(content: String?): Map<String, String> {
  if (content.isNullOrBlank()) return emptyMap()
  val props = Properties()
  props.load(StringReader(content))
  return props.stringPropertyNames().associateWith { key ->
    props.getProperty(key).orEmpty().trim().removeSurrounding("\"").removeSurrounding("'")
  }
}


val envFileProps: Map<String, String> = parsePropertiesText(
  providers.fileContents(rootProject.layout.projectDirectory.file(".env")).asText.orNull
)
val localProps: Map<String, String> = parsePropertiesText(
  providers.fileContents(rootProject.layout.projectDirectory.file("local.properties")).asText.orNull
)


fun readEnvConfig(key: String): String? {
  return envFileProps[key]?.takeIf { it.isNotEmpty() }
    ?: localProps[key]?.takeIf { it.isNotEmpty() }
    ?: providers.environmentVariable(key).orNull
      ?.trim()
      ?.removeSurrounding("\"")
      ?.removeSurrounding("'")
      ?.takeIf { it.isNotEmpty() }
}


val googleTestAdMobPublisherId = "3940256099942544"
val testAdMobAppId = "ca-app-pub-$googleTestAdMobPublisherId~3347511713"
val testAdMobBannerId = "ca-app-pub-$googleTestAdMobPublisherId/9214589741"
val testAdMobInterstitialId = "ca-app-pub-$googleTestAdMobPublisherId/1033173712"
val testAdMobNativeId = "ca-app-pub-$googleTestAdMobPublisherId/2247696110"
val testAdMobRewardedId = "ca-app-pub-$googleTestAdMobPublisherId/5224354917"
val testAdMobAppOpenId = "ca-app-pub-" + googleTestAdMobPublisherId + "/9257395921"


val useProductionAdMob =
  readEnvConfig("ADMOB_USE_PRODUCTION_IDS").equals("true", ignoreCase = true) ||
          readEnvConfig("ADMOB_USE_PROD").equals("true", ignoreCase = true)
val allowTestIdsForClosedTest = readEnvConfig("ADMOB_ALLOW_TEST_IDS_FOR_CLOSED_TEST").equals("true", ignoreCase = true)
val adMobTestDeviceIds = readEnvConfig("ADMOB_TEST_DEVICE_IDS").orEmpty()
val umpDebugGeographyEea = readEnvConfig("UMP_DEBUG_GEOGRAPHY_EEA").equals("true", ignoreCase = true)


val prodAdMobAppId = readEnvConfig("ADMOB_PROD_APP_ID").orEmpty()
val prodAdMobBannerId = readEnvConfig("ADMOB_PROD_BANNER_AD_UNIT_ID").orEmpty()
val prodAdMobInterstitialId = readEnvConfig("ADMOB_PROD_INTERSTITIAL_AD_UNIT_ID").orEmpty()
val prodAdMobNativeId = readEnvConfig("ADMOB_PROD_NATIVE_AD_UNIT_ID").orEmpty()
val prodAdMobRewardedId = readEnvConfig("ADMOB_PROD_REWARDED_AD_UNIT_ID").orEmpty()
val prodAdMobAppOpenId = readEnvConfig("ADMOB_PROD_APP_OPEN_AD_UNIT_ID").orEmpty()


val prodAdMobIdsSnapshot: Map<String, String> = linkedMapOf(
  "ADMOB_PROD_APP_ID" to prodAdMobAppId,
  "ADMOB_PROD_BANNER_AD_UNIT_ID" to prodAdMobBannerId,
  "ADMOB_PROD_INTERSTITIAL_AD_UNIT_ID" to prodAdMobInterstitialId,
  "ADMOB_PROD_NATIVE_AD_UNIT_ID" to prodAdMobNativeId,
  "ADMOB_PROD_REWARDED_AD_UNIT_ID" to prodAdMobRewardedId,
  "ADMOB_PROD_APP_OPEN_AD_UNIT_ID" to prodAdMobAppOpenId,
)


tasks.matching { task ->
  task.name.contains("Release") &&
          !task.name.contains("UnitTest") &&
          !task.name.contains("Lint")
}.configureEach {
  val prodEnabled = useProductionAdMob
  val allowClosedTestIds = allowTestIdsForClosedTest
  val ids = prodAdMobIdsSnapshot
  val testPublisherPrefix = googleTestAdMobPublisherId
  val appIdPattern = "^ca-app-pub-\\d{16}~\\d{10}$"
  val unitIdPattern = "^ca-app-pub-\\d{16}/\\d{10}$"
  doFirst {
    if (!prodEnabled) {
      if (allowClosedTestIds) {
        logger.warn("WARNING: Building Release with Google AdMob TEST IDs (ADMOB_ALLOW_TEST_IDS_FOR_CLOSED_TEST=true). Do NOT promote this build to Production!")
        return@doFirst
      }
      throw GradleException(
        "Production AdMob must be enabled for release builds (set ADMOB_USE_PRODUCTION_IDS=true or ADMOB_USE_PROD=true)."
      )
    }
    val appIdRegex = Regex(appIdPattern)
    val unitIdRegex = Regex(unitIdPattern)
    ids.forEach { (key, value) ->
      if (value.isBlank()) {
        throw GradleException("Missing required production AdMob key '$key' for release build.")
      }
      if (value.contains(testPublisherPrefix)) {
        throw GradleException(
          "Production AdMob key '" + key + "' must not use Google's test publisher prefix (" + testPublisherPrefix + ")."
        )
      }
      val expectedRegex = if (key == "ADMOB_PROD_APP_ID") appIdRegex else unitIdRegex
      if (!expectedRegex.matches(value)) {
        val expectedFormat = if (key == "ADMOB_PROD_APP_ID") {
          "ca-app-pub-<16 digits>~<10 digits>"
        } else {
          "ca-app-pub-<16 digits>/<10 digits>"
        }
        throw GradleException(
          "Production AdMob key '" + key + "' has invalid format '" + value + "' (expected " + expectedFormat + ")."
        )
      }
    }
  }
}


val releaseAdMobAppId = if (useProductionAdMob) prodAdMobAppId else testAdMobAppId
val releaseAdMobBannerId = if (useProductionAdMob) prodAdMobBannerId else testAdMobBannerId
val releaseAdMobInterstitialId = if (useProductionAdMob) prodAdMobInterstitialId else testAdMobInterstitialId
val releaseAdMobNativeId = if (useProductionAdMob) prodAdMobNativeId else testAdMobNativeId
val releaseAdMobRewardedId = if (useProductionAdMob) prodAdMobRewardedId else testAdMobRewardedId
val releaseAdMobAppOpenId = if (useProductionAdMob) prodAdMobAppOpenId else testAdMobAppOpenId


plugins {
  alias(libs.plugins.android.application)
  alias(libs.plugins.kotlin.compose)
  alias(libs.plugins.kotlin.serialization)
  alias(libs.plugins.google.devtools.ksp)
  alias(libs.plugins.secrets)
  alias(libs.plugins.google.services)
}


android {
  namespace = "com.kuroanimelivewallpapers.app"
  compileSdk { version = release(36) { minorApiLevel = 1 } }


  defaultConfig {
    applicationId = "com.kuroanimelivewallpapers.app"
    minSdk = 24
    targetSdk = 36
    versionCode = 10
    versionName = "2.2.1"


    testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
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
      isMinifyEnabled = true
      isShrinkResources = true
      proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
      manifestPlaceholders["ADMOB_APP_ID"] = releaseAdMobAppId
      buildConfigField("String", "ADMOB_APP_ID", "\"$releaseAdMobAppId\"")
      buildConfigField("String", "ADMOB_BANNER_AD_UNIT_ID", "\"$releaseAdMobBannerId\"")
      buildConfigField("String", "ADMOB_INTERSTITIAL_AD_UNIT_ID", "\"$releaseAdMobInterstitialId\"")
      buildConfigField("String", "ADMOB_NATIVE_AD_UNIT_ID", "\"$releaseAdMobNativeId\"")
      buildConfigField("String", "ADMOB_REWARDED_AD_UNIT_ID", "\"$releaseAdMobRewardedId\"")
      buildConfigField("String", "ADMOB_APP_OPEN_AD_UNIT_ID", "\"" + releaseAdMobAppOpenId + "\"")
      buildConfigField("String", "ADMOB_TEST_DEVICE_IDS", "\"\"")
      buildConfigField("boolean", "UMP_DEBUG_GEOGRAPHY_EEA", "false")
      // Do not remove or modify this signingConfig assignment. It is necessary for Android apps in
      signingConfig = signingConfigs.getByName("release")
    }
    debug {
      manifestPlaceholders["ADMOB_APP_ID"] = testAdMobAppId
      buildConfigField("String", "ADMOB_APP_ID", "\"$testAdMobAppId\"")
      buildConfigField("String", "ADMOB_BANNER_AD_UNIT_ID", "\"$testAdMobBannerId\"")
      buildConfigField("String", "ADMOB_INTERSTITIAL_AD_UNIT_ID", "\"$testAdMobInterstitialId\"")
      buildConfigField("String", "ADMOB_NATIVE_AD_UNIT_ID", "\"$testAdMobNativeId\"")
      buildConfigField("String", "ADMOB_REWARDED_AD_UNIT_ID", "\"$testAdMobRewardedId\"")
      buildConfigField("String", "ADMOB_APP_OPEN_AD_UNIT_ID", "\"" + testAdMobAppOpenId + "\"")
      buildConfigField("String", "ADMOB_TEST_DEVICE_IDS", "\"$adMobTestDeviceIds\"")
      buildConfigField("boolean", "UMP_DEBUG_GEOGRAPHY_EEA", "$umpDebugGeographyEea")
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
  testOptions {
    unitTests {
      isIncludeAndroidResources = true
      all {
        val localRobolectricDir = file("/home/appuser/.m2/repository/org/robolectric/android-all-instrumented/16-robolectric-13921718-i7")
        if (localRobolectricDir.isDirectory) {
          it.systemProperty("robolectric.offline", "true")
          it.systemProperty("robolectric.dependency.dir", localRobolectricDir.absolutePath)
        }
      }
    }
  }
  dependenciesInfo {
    includeInApk = false
    includeInBundle = true
  }
}


ksp {
  arg("room.schemaLocation", "$projectDir/schemas")
}


composeCompiler {
  stabilityConfigurationFiles.add(
    layout.projectDirectory.file("compose_compiler_config.conf")
  )
}


// Configure the Secrets Gradle Plugin to use .env and .env.example files
// to match the convention used in Web projects.
secrets {
  propertiesFileName = ".env"
  defaultPropertiesFileName = ".env.example"
  // Block arbitrary .env keys from leaking into BuildConfig; AdMob/UMP fields are injected explicitly above.
  ignoreList.add(".*")
}


googleServices { missingGoogleServicesStrategy = MissingGoogleServicesStrategy.WARN }


// Some unused dependencies are commented out below instead of being removed.
// This makes it easy to add them back in the future if needed.
dependencies {
  implementation(platform(libs.androidx.compose.bom))
  implementation(platform(libs.firebase.bom))
  // implementation(libs.accompanist.permissions)
  implementation(libs.androidx.activity.compose)
  // implementation(libs.androidx.camera.camera2)
  // implementation(libs.androidx.camera.core)
  // implementation(libs.androidx.camera.lifecycle)
  // implementation(libs.androidx.camera.view)
  implementation(libs.androidx.compose.material.icons.core)
  implementation(libs.androidx.compose.material3)
  implementation(libs.androidx.compose.ui)
  implementation(libs.androidx.compose.ui.graphics)
  implementation(libs.androidx.compose.ui.tooling.preview)
  implementation(libs.androidx.core.ktx)
  implementation(libs.androidx.fragment.ktx)
  implementation(libs.androidx.datastore.preferences)
  implementation(libs.androidx.lifecycle.process)
  implementation(libs.androidx.lifecycle.runtime.compose)
  implementation(libs.androidx.lifecycle.runtime.ktx)
  implementation(libs.androidx.lifecycle.viewmodel.compose)
  implementation(libs.androidx.navigation.compose)
  implementation(libs.androidx.room.ktx)
  implementation(libs.androidx.room.runtime)
  implementation(libs.coil.compose)
  // implementation(libs.coil.video)
  implementation(libs.converter.moshi)
  implementation(libs.firebase.analytics)
  implementation(libs.firebase.config)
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
  implementation(libs.kotlinx.serialization.json)
  implementation(libs.logging.interceptor)
  // implementation(libs.moshi.kotlin)
  implementation(libs.okhttp)
  // implementation(libs.play.services.location)
  implementation(libs.retrofit)
  implementation(libs.androidx.media3.exoplayer)
  implementation(libs.androidx.media3.datasource.okhttp)
  // implementation(libs.androidx.media3.effect)
  implementation(libs.androidx.media3.ui)
  implementation(libs.play.services.ads)
  implementation(libs.user.messaging.platform)
  testImplementation(libs.androidx.compose.ui.test.junit4)
  testImplementation(libs.androidx.core)
  testImplementation(libs.androidx.junit)
  testImplementation(libs.junit)
  testImplementation(libs.kotlinx.coroutines.test)
  testImplementation(libs.moshi.kotlin)
  testImplementation(libs.robolectric)
  androidTestImplementation(platform(libs.androidx.compose.bom))
  androidTestImplementation(libs.androidx.compose.ui.test.junit4)
  androidTestImplementation(libs.androidx.espresso.core)
  androidTestImplementation(libs.androidx.junit)
  androidTestImplementation(libs.androidx.runner)
  debugImplementation(libs.androidx.compose.ui.test.manifest)
  debugImplementation(libs.androidx.compose.ui.tooling)
  "ksp"(libs.androidx.room.compiler)
  "ksp"(libs.moshi.kotlin.codegen)
}
