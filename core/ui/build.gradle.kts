plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}
android {
    namespace = "app.ottermsg.core.ui"
    compileSdk = 36
    defaultConfig { minSdk = 26 }
    buildFeatures { compose = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_21; targetCompatibility = JavaVersion.VERSION_21 }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        // Roborazzi screenshots (test-only): always recorded into build/, which git ignores
        unitTests.all {
            it.systemProperty("roborazzi.test.record", "true")
            // EmptyStateIconTest scans feature sources: re-run (never cache) when they change
            it.inputs.files(fileTree("../../feature") { include("*/src/main/**/*.kt") }).withPropertyName("featureSources")
                .withPathSensitivity(PathSensitivity.RELATIVE)
        }
    }
}
kotlin { jvmToolchain(21) }
dependencies {
    api(platform(libs.compose.bom)); api(libs.compose.ui); api(libs.compose.material3)
    api(libs.compose.ui.tooling.preview); debugImplementation(libs.compose.ui.tooling)
    api(libs.compose.material.icons)
    implementation(project(":core:proto")) // GroupEvent rendering
    testImplementation(libs.junit); testImplementation(libs.robolectric)
    testImplementation(libs.compose.ui.test.junit4); testImplementation(libs.compose.ui.test.manifest)
    testImplementation(libs.roborazzi); testImplementation(libs.roborazzi.compose)
}
