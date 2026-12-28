import java.util.Properties

plugins { id("com.android.application"); id("org.jetbrains.kotlin.android") }

// Who signs a release. The file stays on your computer: Git ignores it. See docs/RELEASE.md.
val keys = Properties().apply { rootProject.file("keystore.properties").takeIf { it.isFile }?.inputStream()?.use(::load) }
// Where reports about answers go, and the page with the privacy policy. Google Play needs both.
val reportEmail = (findProperty("ppsuite.reportEmail") as String?).orEmpty()
val privacyUrl = (findProperty("ppsuite.privacyUrl") as String?).orEmpty()

android {
    namespace = "com.ppsuite.app"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.ppsuite.app"
        minSdk = 26; targetSdk = 36; versionCode = 5; versionName = "0.5.0"
        ndk { abiFilters += "arm64-v8a" }
        buildConfigField("String", "REPORT_EMAIL", "\"$reportEmail\"")
        buildConfigField("String", "PRIVACY_URL", "\"$privacyUrl\"")
    }
    signingConfigs {
        if (keys.isNotEmpty()) create("play") {
            storeFile = rootProject.file(keys.getProperty("storeFile")); storePassword = keys.getProperty("storePassword")
            keyAlias = keys.getProperty("keyAlias"); keyPassword = keys.getProperty("keyPassword")
        }
    }
    flavorDimensions += "store"
    productFlavors {
        // For downloading directly. It fetches its tools and can add more. An update of the app people already have.
        // Signed with the same test key as the copies already on phones. With another key Android refuses the update, and
        // uninstalling first would delete everyone's projects. Build it on the computer that built those.
        create("full") { dimension = "store"; isDefault = true; signingConfig = signingConfigs.getByName("debug") }
        // For Google Play. Everything is packed inside. Its own name, so both can be on one phone. It can't change after the first upload.
        create("play") { dimension = "store"; applicationId = "com.ppsuite.play"; signingConfig = signingConfigs.findByName("play") }
    }
    buildTypes {
        release { isDebuggable = false; isMinifyEnabled = false }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
    composeOptions { kotlinCompilerExtensionVersion = "1.5.14" }
    packaging {
        resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" }
        // proot and its loader are programs: they must be real files in the native library folder to be run.
        // libtermux.so comes from native/build-libtermux.sh; the published one can't load with 16 KB pages.
        jniLibs { useLegacyPackaging = true; pickFirsts += "lib/arm64-v8a/libtermux.so" }
    }
}

// A release that Google would turn away, or that couldn't start, should fail here and not later.
tasks.configureEach {
    if (name == "prePlayReleaseBuild") doFirst {
        val missing = listOfNotNull(
            "ppsuite.reportEmail in gradle.properties or with -P".takeIf { reportEmail.isEmpty() },
            "ppsuite.privacyUrl in gradle.properties or with -P".takeIf { privacyUrl.isEmpty() },
            "keystore.properties".takeIf { keys.isEmpty },
            "the packed Linux: run native/build-play-image.sh".takeIf { !file("src/play/assets/alpine-rootfs.bin").isFile },
        )
        if (missing.isNotEmpty()) throw GradleException("The Play version still needs:\n" + missing.joinToString("\n") { "- $it" })
    }
}

dependencies {
    implementation(project(":core"))
    implementation("com.github.termux.termux-app:terminal-view:v0.118.3")
    implementation("com.github.termux.termux-app:terminal-emulator:v0.118.3")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.2")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.6")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-extended")
}
