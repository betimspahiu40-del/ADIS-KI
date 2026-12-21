plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}
android {
    namespace = "de.adis.ai"
    compileSdk = 35
    buildToolsVersion = "35.0.0"
    defaultConfig {
        applicationId = "de.adis.ai"
        minSdk = 26
        targetSdk = 35
        versionCode = 28
        versionName = "0.1.29"
        resValue("string", "app_name", "ADIS KI")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    buildTypes {
        debug {
            val recoveryQa = providers.gradleProperty("adisRecoveryQa").orNull == "true"
            val contextQa = providers.gradleProperty("adisContextQa").orNull == "true"
            val personal = providers.gradleProperty("adisPairingAssets").isPresent && !contextQa && !recoveryQa
            val personalPackage = providers.gradleProperty("adisPersonalPackage").orNull == "standard"
            applicationIdSuffix = when {
                recoveryQa -> ".debug.recoveryqa"
                contextQa -> ".debug.contextqa"
                personal && personalPackage -> null
                else -> ".debug.fix"
            }
            // Keep the installed phone's package and signature, without enabling
            // debugging in a personally provisioned distribution.
            isDebuggable = !personal
            versionNameSuffix = if (personal) "-personal" else "-debug"
            resValue("string", "app_name", "ADIS KI")
        }
        release {
            // Install over the original preview without shipping a debuggable build.
            if (providers.gradleProperty("adisPhoneUpdate").orNull == "true") {
                applicationIdSuffix = ".debug.fix"
                versionNameSuffix = "-update"
            }
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true; buildConfig = true; aidl = true }
    packaging { resources.excludes += "/META-INF/{AL2.0,LGPL2.1}" }
    // The full checkout and the packaged source tree put shared assets at different depths.
    val languages = listOf("../../desktop", "../..", "../../..").map { file("$it/clients/flutter/assets/i18n") }
        .first { it.resolve("en.json").isFile }
    sourceSets.getByName("main").assets.srcDir(languages)
    providers.gradleProperty("adisPairingAssets").orNull?.let { sourceSets.getByName("debug").assets.srcDir(file(it)) }
}
dependencies {
    implementation("com.google.android.gms:play-services-auth-blockstore:16.4.0")
    // Block Store also pulls an older FragmentActivity, incompatible with Activity Result APIs.
    implementation("androidx.fragment:fragment:1.8.6")
    implementation("com.google.zxing:core:3.5.4")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
    testImplementation("junit:junit:4.13.2")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    testImplementation("com.squareup.okhttp3:okhttp-tls:4.12.0")
    testImplementation("org.json:json:20240303")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
    androidTestImplementation("com.squareup.okhttp3:okhttp-tls:4.12.0")
}
