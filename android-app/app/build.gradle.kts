plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.jaredsburrows.license")
}

android {
    namespace = "dev.lazyremote.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.lazyremote.app"
        minSdk = 29
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0"
    }

    buildFeatures {
        compose = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        unitTests {
            // The test that opens the app shows its real screens.
            isIncludeAndroidResources = true
        }
    }

    lint {
        warningsAsErrors = true
        // New library versions appear on their own, without any change here, so they are not warnings.
        informational += "GradleDependency"
        // The same goes for new Android versions: lint compares the target with the newest one on the machine.
        informational += "OldTargetApi"
        // The launcher icon waits for an approved design.
        informational += "MissingApplicationIcon"
    }
}

// Input of scripts/generate-notices.sh. Nothing is copied into the APK.
licenseReport {
    generateCsvReport = true
    generateHtmlReport = false
    generateJsonReport = false
    generateTextReport = false
    copyCsvReportToAssets = false
    copyHtmlReportToAssets = false
    copyJsonReportToAssets = false
    copyTextReportToAssets = false
}

dependencies {
    implementation(project(":client-core"))
    implementation(project(":protocol"))
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation(platform("androidx.compose:compose-bom:2024.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.camera:camera-core:1.4.1")
    implementation("androidx.camera:camera-camera2:1.4.1")
    implementation("androidx.camera:camera-lifecycle:1.4.1")
    implementation("androidx.camera:camera-view:1.4.1")
    implementation("com.google.mlkit:barcode-scanning:17.3.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.14.1")
    testImplementation(platform("androidx.compose:compose-bom:2024.12.01"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
}
