import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

val signing = Properties().apply {
    val f = rootProject.file("keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "dev.repos.client"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig {
        applicationId = "dev.repos.client"
        minSdk = 29
        targetSdk = 36
        versionCode = 11
        versionName = "1.8"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    signingConfigs {
        create("release") {
            storeFile = rootProject.file("release.keystore")
            storePassword = signing.getProperty("password")
            keyAlias = "app"
            keyPassword = signing.getProperty("password")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            // the parsers are built for every kind of chip, and phones since android 10 nearly all have this one
            ndk { abiFilters += "arm64-v8a" }
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.getByName("release")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.systemProperty("roborazzi.test.record", "true")
            it.maxParallelForks = 2
        }
    }
    // packs the parsers, which makes the download much smaller
    packaging { jniLibs.useLegacyPackaging = true }
    dependenciesInfo { includeInApk = false }
}

dependencies {
    val bom = platform("androidx.compose:compose-bom:2026.12.00")
    implementation(bom)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("org.jsoup:jsoup:1.24.1")
    implementation("io.github.mataku:compose-syntax-highlight-core:0.13.0")
    implementation("io.github.mataku:compose-syntax-highlight-rust:0.13.0")
    implementation("io.github.mataku:compose-syntax-highlight-kotlin:0.13.0")
    implementation("io.github.mataku:compose-syntax-highlight-typescript:0.13.0")
    implementation("io.github.mataku:compose-syntax-highlight-javascript:0.13.0")
    implementation("io.github.mataku:compose-syntax-highlight-python:0.13.0")
    implementation("io.github.mataku:compose-syntax-highlight-go:0.13.0")
    implementation("io.github.mataku:compose-syntax-highlight-java:0.13.0")
    implementation("io.github.mataku:compose-syntax-highlight-html:0.13.0")
    implementation("io.github.mataku:compose-syntax-highlight-css:0.13.0")
    implementation("io.github.mataku:compose-syntax-highlight-json:0.13.0")
    implementation("io.github.mataku:compose-syntax-highlight-yaml:0.13.0")
    implementation("io.github.mataku:compose-syntax-highlight-toml:0.13.0")
    implementation("io.github.mataku:compose-syntax-highlight-bash:0.13.0")
    implementation("io.github.mataku:compose-syntax-highlight-xml:0.13.0")
    implementation("io.github.mataku:compose-syntax-highlight-ruby:0.13.0")
    implementation("io.github.mataku:compose-syntax-highlight-swift:0.13.0")
    androidTestImplementation(bom)
    androidTestImplementation("androidx.test:core:1.7.0")
    androidTestImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("com.squareup.okhttp3:mockwebserver3:5.5.1")
    testImplementation(bom)
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("com.squareup.okhttp3:mockwebserver3:5.5.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.82.0")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
