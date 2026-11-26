plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}
android {
    namespace = "app.ottermsg.feature.calls"
    compileSdk = 36
    defaultConfig { minSdk = 26; testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner" }
    buildFeatures { compose = true }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_21; targetCompatibility = JavaVersion.VERSION_21 }
    testOptions {
        unitTests.isIncludeAndroidResources = true
        // Roborazzi screenshots (test-only): always recorded into build/, which git ignores
        unitTests.all { it.systemProperty("roborazzi.test.record", "true") }
    }
}
kotlin { jvmToolchain(21) }
dependencies {
    implementation(project(":core:ui")); implementation(project(":core:data"))
    implementation(libs.androidx.lifecycle.runtime.compose); implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.hilt.android); ksp(libs.hilt.compiler); implementation(libs.hilt.navigation.compose)
    implementation(libs.compose.material.icons); implementation(libs.androidx.activity.compose)
    implementation(libs.webrtc.android); implementation(libs.androidx.core.telecom)
    testImplementation(libs.junit); testImplementation(libs.robolectric); testImplementation(libs.coroutines.test)
    testImplementation(libs.compose.ui.test.junit4); testImplementation(libs.compose.ui.test.manifest)
    testImplementation(libs.roborazzi); testImplementation(libs.roborazzi.compose)
    androidTestImplementation(libs.junit); androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit); androidTestImplementation(libs.coroutines.test)
}
// CameraEntryPointsTest scans every module's src/main: make those files test inputs, or Gradle would keep an
// up-to-date (or cached) pass after a new camera caller appears in another module.
tasks.withType<Test>().configureEach {
    inputs.files(fileTree(rootDir) {
        include("**/src/main/**/*.kt", "**/src/main/**/*.java")
        exclude("**/build/**", ".gradle/**", ".kotlin/**")
    }).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("projectMainSources")
}
