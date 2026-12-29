import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// The upload key (not committed): android/signing.properties with storeFile, storePassword, keyAlias, keyPassword.
val signing = Properties().apply {
    rootProject.file("signing.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
}

android {
    namespace = "com.saturnstudio.tinykey"
    compileSdk = 36
    ndkVersion = "27.0.12077973"

    defaultConfig {
        applicationId = "com.saturnstudio.tinykey"
        minSdk = 28
        targetSdk = 36
        versionCode = (project.findProperty("versionCode") as String?)?.toIntOrNull() ?: 10
        versionName = (project.findProperty("versionName") as String?) ?: "0.1.2-custom"
        ndk { abiFilters += "arm64-v8a" }          // tinyasr is built for 64-bit ARM only
        externalNativeBuild { cmake { arguments += "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON" } }
    }
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt") } }

    signingConfigs {
        if (signing.isNotEmpty()) create("upload") {
            storeFile = rootProject.file(signing.getProperty("storeFile"))
            storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = signing.getProperty("keyPassword")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("upload")
        }
    }
    // The models are mapped straight from the APK, so they must lie there as they are.
    androidResources { noCompress += listOf("tzf", "onnx", "bin") }
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("bundled"))
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true }
}

// The same models as the iPhone app, and the licenses shown in the settings.
val bundleModels by tasks.registering(Sync::class) {
    val repo = rootProject.layout.projectDirectory.dir("..")
    into(layout.buildDirectory.dir("bundled"))
    from(repo.dir("Models")) { include("*.tzf", "*.onnx", "*.bin"); into("models") }
    from(repo.file("LICENSE"))
    from(rootProject.file("NOTICES.txt"))
    doFirst {
        check(repo.file("Models/ko.tzf").asFile.exists()) { "No models yet: run scripts/build_tinyasr_android.sh first" }
    }
}
tasks.named("preBuild") { dependsOn(bundleModels) }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.12.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.customview:customview:1.2.0")
    testImplementation("junit:junit:4.13.2")
}
