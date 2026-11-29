plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}
android {
    namespace = "app.ottermsg.feature.conversation"
    compileSdk = 36
    defaultConfig { minSdk = 26 }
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
    implementation(project(":feature:location")) // location bubble, sharing strip (M11, D143)
    implementation(project(":feature:media")) // file taps, risky warning, kind icons shared with the media tabs (D149)
    implementation(libs.androidx.lifecycle.runtime.compose); implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.hilt.android); ksp(libs.hilt.compiler); implementation(libs.hilt.navigation.compose)
    implementation(libs.compose.material.icons); implementation(libs.androidx.activity.compose); implementation(libs.androidx.core.ktx); implementation(libs.androidx.exifinterface)
    testImplementation(libs.junit); testImplementation(libs.robolectric); testImplementation(libs.coroutines.test)
    testImplementation(libs.compose.ui.test.junit4); testImplementation(libs.compose.ui.test.manifest)
    testImplementation(libs.androidx.test.espresso)
    testImplementation(libs.roborazzi); testImplementation(libs.roborazzi.compose)
}
