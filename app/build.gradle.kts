plugins { id("com.android.application"); id("org.jetbrains.kotlin.android"); id("org.jetbrains.kotlin.plugin.compose"); id("com.google.devtools.ksp") }

// Release signing (optional, gitignored keystore.properties + *.jks at repo
// root): when present, the release build is signed with it; when absent,
// assembleRelease stays unsigned. See keystore.properties.example.
val releaseProps = mutableMapOf<String, String>()
rootProject.file("keystore.properties").takeIf { it.exists() }?.useLines { lines ->
    lines.forEach { line ->
        val parts = line.split("=", limit = 2)
        if (parts.size == 2) releaseProps[parts[0].trim()] = parts[1].trim()
    }
}
val hasReleaseKey = releaseProps["storeFile"] != null
// Android can request Indonesian as legacy "in". Maintain one translation source.
val legacyIndonesianResources = tasks.register<Sync>("legacyIndonesianResources") {
    from("src/main/res/values-id") { into("values-in") }
    into(layout.buildDirectory.dir("generated/legacyIndonesian/res"))
}
android {
 sourceSets.getByName("main").res.srcDir(layout.buildDirectory.dir("generated/legacyIndonesian/res"))
 tasks.named("preBuild").configure { dependsOn(legacyIndonesianResources) }
 sourceSets.getByName("androidTest").assets.srcDir("$projectDir/schemas")
 androidResources { localeFilters += listOf("en", "id", "in", "ja", "ko", "zh-rCN") }
 namespace = "com.sonora"
 buildToolsVersion = "35.0.0"
 // InnerTubeX's AAR requires compiling against 37; targetSdk (runtime behaviour) stays 36.
 compileSdk = 37
 defaultConfig {
  testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  applicationId = "com.sonora"
  if (providers.gradleProperty("isolatedQa").orNull == "true") applicationId = "com.sonora.streamingqa"
  fun publicId(key: String) = providers.gradleProperty(key).orNull.orEmpty().also {
      require(it.matches(Regex("[a-zA-Z0-9._-]*")))
  }
  for (key in listOf("SPOTIFY_CLIENT_ID", "GOOGLE_WEB_CLIENT_ID", "SPOTIFY_REDIRECT_HOST")) {
      buildConfigField("String", key, "\"${publicId(key)}\"")
  }
  // BotGuard (PoToken) API key: public client key, but kept out of source so
  // secret scanners stay quiet. Set youtubeBotguardApiKey in the gitignored
  // local.properties (or -PYOUTUBE_BOTGUARD_API_KEY=...); empty disables PoToken minting.
  val localProps = mutableMapOf<String, String>()
  rootProject.file("local.properties").takeIf { it.exists() }?.useLines { lines ->
      lines.forEach { line ->
          val parts = line.split("=", limit = 2)
          if (parts.size == 2) localProps[parts[0].trim()] = parts[1].trim()
      }
  }
  val botguardKey = localProps["youtubeBotguardApiKey"]
      ?: providers.gradleProperty("YOUTUBE_BOTGUARD_API_KEY").orNull.orEmpty()
  require(botguardKey.matches(Regex("[a-zA-Z0-9._-]*"))) { "Invalid YOUTUBE_BOTGUARD_API_KEY" }
  buildConfigField("String", "YOUTUBE_BOTGUARD_API_KEY", "\"$botguardKey\"")
  manifestPlaceholders["redirectHostName"] = publicId("SPOTIFY_REDIRECT_HOST").ifBlank { "disabled.invalid" }
  manifestPlaceholders["redirectSchemeName"] = "https"
  minSdk = 26
  targetSdk = 36
  // 1.2 Stable follows the 1.5.0 build (10) in Android's update order.
  versionCode = 11
  versionName = "1.2"
  ndk {
   // ARM64 by default; -PsonoraUniversal=true includes all four ABIs.
   abiFilters += "arm64-v8a"
   if (providers.gradleProperty("sonoraUniversal").orNull == "true") {
    abiFilters += listOf("armeabi-v7a", "x86", "x86_64")
   }
  }
 }
 signingConfigs {
  create("release") {
   if (hasReleaseKey) {
    storeFile = rootProject.file(releaseProps.getValue("storeFile"))
    storePassword = releaseProps["storePassword"]
    keyAlias = releaseProps["keyAlias"]
    keyPassword = releaseProps["keyPassword"]
   }
  }
 }
 buildTypes {
  debug {
   // Use SONORA's local release key for the on-device debug helper so it can
   // update the installed app in place without clearing its library data.
   if (hasReleaseKey) signingConfig = signingConfigs.getByName("release")
  }
  release {
   isMinifyEnabled = true
   isShrinkResources = true
   proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
   if (hasReleaseKey) signingConfig = signingConfigs.getByName("release")
  }
 }
 packaging.resources.merges += setOf("META-INF/CONTRIBUTORS.md", "META-INF/LICENSE.md")
 buildFeatures { compose = true; buildConfig = true }
 compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }

}
dependencies {
 implementation("io.coil-kt:coil-compose:2.7.0")
 implementation("androidx.browser:browser:1.10.0")
 // Keep Room's generated serializers and their default interface methods in the same DEX.
 debugImplementation("androidx.room:room-migration:2.8.4")
 testImplementation("org.json:json:20240303")
 implementation("com.squareup.okhttp3:okhttp:5.3.2")
 // YouTube Music: InnerTubeX extraction (same pin as the BitChord reference) + Ktor/serialization at its versions.
 implementation("io.ktor:ktor-client-core:3.5.2")
 implementation("io.ktor:ktor-client-okhttp:3.5.2")
 implementation("io.ktor:ktor-client-content-negotiation:3.5.2")
 implementation("io.ktor:ktor-serialization-kotlinx-json:3.5.2")
 implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
 implementation("com.github.MetrolistGroup.innertubex:innertubex-android:v0.13.2")
 implementation("androidx.security:security-crypto:1.1.0")
 implementation("com.spotify.android:app-remote:0.8.0@aar")
 implementation("com.spotify.android:auth:2.1.0")
 implementation("com.google.code.gson:gson:2.11.0")
 implementation("androidx.credentials:credentials-play-services-auth:1.5.0")
 implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")
 androidTestImplementation("androidx.room:room-testing:2.8.4")
 androidTestImplementation(platform("androidx.compose:compose-bom:2025.11.01"))
 androidTestImplementation("androidx.compose.ui:ui-test-junit4")
 androidTestImplementation("androidx.test:runner:1.7.0")
 debugImplementation("androidx.compose.ui:ui-test-manifest")
 implementation("com.atilika.kuromoji:kuromoji-ipadic:0.9.0")
 implementation(project(":core-audio"))
 implementation("androidx.media3:media3-common:1.8.0")
 implementation("androidx.room:room-runtime:2.8.4")
 implementation("androidx.room:room-ktx:2.8.4")
 implementation("androidx.work:work-runtime-ktx:2.12.0")
 implementation("androidx.documentfile:documentfile:1.0.1")
 implementation("androidx.datastore:datastore-preferences:1.3.0")
 ksp("androidx.room:room-compiler:2.8.4")
 implementation(platform("androidx.compose:compose-bom:2025.11.01"))
 implementation("androidx.activity:activity-compose:1.12.0")
 implementation("androidx.compose.material3:material3")
 implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
 implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
 implementation("androidx.media3:media3-exoplayer:1.8.0")
    implementation("androidx.media3:media3-ui:1.8.0")
 implementation("androidx.media3:media3-session:1.8.0")
 implementation("dev.chrisbanes.haze:haze:1.3.1")
 testImplementation("junit:junit:4.13.2")
 testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
 testImplementation("org.mockito:mockito-core:5.18.0")
 testImplementation("com.squareup.okhttp3:mockwebserver:5.3.2")
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

ksp { arg("room.schemaLocation", "$projectDir/schemas") }
