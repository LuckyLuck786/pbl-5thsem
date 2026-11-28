import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

// Optional GitHub OAuth app client ID for device-flow sign-in (not a secret). Set delta.githubClientId in local.properties.
val localProps = Properties().apply { rootProject.file("local.properties").takeIf { it.isFile }?.inputStream()?.use { load(it) } }
val githubClientId: String = localProps.getProperty("delta.githubClientId") ?: (findProperty("delta.githubClientId") as String?) ?: ""

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "com.changescope"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.changescope"
        minSdk = 26
        targetSdk = 35
        versionCode = 3
        versionName = "2.0.0"
        buildConfigField("String", "GITHUB_CLIENT_ID", "\"$githubClientId\"")
    }
    buildTypes {
        release {
            // R8 shrinking and optimisation make Graphify several times faster on a phone than a debug build.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Signed with the local debug key so it installs from Android Studio; use your own keystore before publishing.
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlin {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    // AGP 8.5's lint worker crashes under Gradle 9.6 (MessageBus disposed); skip the release-time lint gate.
    lint { checkReleaseBuilds = false }
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.core:core-ktx:1.13.1")
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    testImplementation(libs.junit)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.junit)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    debugImplementation(libs.androidx.compose.ui.tooling)
}
