plugins { id("com.android.application"); id("org.jetbrains.kotlin.android"); id("org.jetbrains.kotlin.plugin.compose"); id("org.jetbrains.kotlin.kapt") }
android {
 namespace = "com.sonora"
 buildToolsVersion = "35.0.0"
 compileSdk = 36
 defaultConfig { applicationId = "com.sonora"; minSdk = 26; targetSdk = 36; versionCode = 1; versionName = "1.0" }
 buildFeatures { compose = true; buildConfig = true }
 compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }

}
dependencies {
 implementation(project(":core-audio"))
 implementation("androidx.room:room-runtime:2.8.4")
 implementation("androidx.room:room-ktx:2.8.4")
 kapt("androidx.room:room-compiler:2.8.4")
 implementation(platform("androidx.compose:compose-bom:2025.11.01"))
 implementation("androidx.activity:activity-compose:1.12.0")
 implementation("androidx.compose.material3:material3")
 implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")
 implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
 implementation("androidx.media3:media3-exoplayer:1.8.0")
 implementation("androidx.media3:media3-session:1.8.0")
 testImplementation("junit:junit:4.13.2")
}
kotlin { compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) } }

kapt { arguments { arg("room.schemaLocation", "$projectDir/schemas") } }
