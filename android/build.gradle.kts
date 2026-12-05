plugins {
    id("com.android.application") version "9.5.0"
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21"
}

android {
    namespace = "dev.eco"
    compileSdk = 37
    defaultConfig { applicationId = "dev.animesh.eco"; minSdk = 33; targetSdk = 36; versionCode = 1; versionName = "0.1.0" }
    buildFeatures { compose = true }
    // Release key lives outside the repo: ecoStoreFile / ecoStorePassword in ~/.gradle/gradle.properties. Without them, release is unsigned.
    signingConfigs {
        create("release") {
            providers.gradleProperty("ecoStoreFile").orNull?.let {
                storeFile = file(it); storePassword = providers.gradleProperty("ecoStorePassword").get(); keyAlias = "ecosystem"; keyPassword = storePassword
            }
        }
    }
    buildTypes { getByName("release") { signingConfigs.getByName("release").takeIf { it.storeFile != null }?.let { signingConfig = it } } }
}

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")
    implementation("com.google.android.gms:play-services-mlkit-document-scanner:16.0.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20260814")
}
