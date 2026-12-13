plugins { id("com.android.application"); id("org.jetbrains.kotlin.android"); id("org.jetbrains.kotlin.plugin.compose"); id("org.jetbrains.kotlin.kapt") }
android {
 namespace = "com.sonora"
 buildToolsVersion = "35.0.0"
 compileSdk = 36
 defaultConfig {
  testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
  applicationId = "com.sonora"
  minSdk = 26
  targetSdk = 36
  versionCode = 1
  versionName = "1.0"
  ndk { abiFilters += "arm64-v8a" }
 }
 packaging.resources.merges += setOf("META-INF/CONTRIBUTORS.md", "META-INF/LICENSE.md")
 buildFeatures { compose = true; buildConfig = true }
 compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }

}
dependencies {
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
 kapt("androidx.room:room-compiler:2.8.4")
 implementation(platform("androidx.compose:compose-bom:2025.11.01"))
 implementation("androidx.activity:activity-compose:1.12.0")
 implementation("androidx.compose.material3:material3")
 implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
 implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
 implementation("androidx.media3:media3-exoplayer:1.8.0")
 implementation("androidx.media3:media3-session:1.8.0")
 implementation("dev.chrisbanes.haze:haze:1.3.1")
 testImplementation("junit:junit:4.13.2")
 testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
 testImplementation("org.mockito:mockito-core:5.18.0")
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

kapt { arguments { arg("room.schemaLocation", "$projectDir/schemas") } }
