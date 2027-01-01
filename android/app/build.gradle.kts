plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.kapt")
}
val ciKeystorePath = providers.environmentVariable("SPORTSPILOT_KEYSTORE_PATH").orNull
val ciKeystorePassword = providers.environmentVariable("SPORTSPILOT_KEYSTORE_PASSWORD").orNull
val ciKeyAlias = providers.environmentVariable("SPORTSPILOT_KEY_ALIAS").orNull
android {
    namespace = "com.sportspilot.app"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.sportspilot.app"
        minSdk = 26
        targetSdk = 35
        // Repository-wide Actions run_number is monotonic across workflow runs.
        versionCode = providers.gradleProperty("versionCode")
            .orElse(providers.environmentVariable("GITHUB_RUN_NUMBER"))
            .orElse("2")
            .get()
            .toInt()
        versionName = "0.2.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    if (ciKeystorePath != null) {
        require(!ciKeystorePassword.isNullOrBlank()) {
            "SPORTSPILOT_KEYSTORE_PASSWORD is required when SPORTSPILOT_KEYSTORE_PATH is set"
        }
        require(!ciKeyAlias.isNullOrBlank()) {
            "SPORTSPILOT_KEY_ALIAS is required when SPORTSPILOT_KEYSTORE_PATH is set"
        }
        signingConfigs {
            create("ciStable") {
                storeFile = file(ciKeystorePath)
                storePassword = ciKeystorePassword
                keyAlias = ciKeyAlias
                keyPassword = ciKeystorePassword
            }
        }
        buildTypes {
            getByName("debug") {
                signingConfig = signingConfigs.getByName("ciStable")
            }
        }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
kapt {
    arguments { arg("room.schemaLocation", "$projectDir/schemas") }
}
val buildRustAndroid by tasks.registering(Exec::class) {
    workingDir(rootProject.projectDir)
    commandLine(
        "cargo", "ndk",
        "-t", "arm64-v8a",
        "-t", "x86_64",
        "-o", file("src/main/jniLibs").absolutePath,
        "build", "--release", "-p", "sportspilot-core"
    )
}
tasks.named("preBuild").configure { dependsOn(buildRustAndroid) }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.10.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("androidx.work:work-runtime-ktx:2.10.0")
    // On-device OCR; no screenshots or roulette data are uploaded.
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    kapt("androidx.room:room-compiler:2.6.1")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
    // Android stubs do not implement org.json in local JVM tests; use the real parser.
    testImplementation("org.json:json:20240303")
    androidTestImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
}
