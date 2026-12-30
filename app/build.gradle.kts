plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "io.github.amoghsutar.elio"
    compileSdk = 36
    defaultConfig {
        applicationId = "io.github.amoghsutar.elio"
        minSdk = 29
        targetSdk = 36
        versionCode = (findProperty("elioCode") as String?)?.toInt() ?: 11
        versionName = findProperty("elioName") as String? ?: "0.9.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    // The permanent key lives only in GitHub's secret storage. Without it, a temporary debug key is used.
    val keyFile = System.getenv("ELIO_KEY_FILE")
    signingConfigs {
        if (keyFile != null) create("permanent") {
            storeFile = file(keyFile)
            storePassword = System.getenv("ELIO_KEY_PASSWORD")
            keyAlias = "elio"
            keyPassword = System.getenv("ELIO_KEY_PASSWORD")
        }
    }
    buildTypes {
        release { signingConfig = signingConfigs.getByName(if (keyFile != null) "permanent" else "debug") }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlin { jvmToolchain(17) }
    lint { textReport = true; textOutput = file("build/lint.txt") }
    testOptions.unitTests.all { it.testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL } }
}

dependencies {
    val ink = "1.0.0"
    implementation("androidx.ink:ink-authoring:$ink")
    implementation("androidx.ink:ink-brush:$ink")
    implementation("androidx.ink:ink-geometry:$ink")
    implementation("androidx.ink:ink-rendering:$ink")
    implementation("androidx.ink:ink-strokes:$ink")
    implementation("androidx.input:input-motionprediction:1.0.0")
    implementation("androidx.webkit:webkit:1.14.0")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.activity:activity-ktx:1.11.0")
    implementation("com.google.android.gms:play-services-auth:21.4.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20250517")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:core-ktx:1.7.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
}
