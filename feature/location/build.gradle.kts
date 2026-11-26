plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}
android {
    namespace = "app.ottermsg.feature.location"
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
    implementation(libs.room.runtime) // OtterDatabase (a RoomDatabase) for live_locations and contacts
    implementation(libs.androidx.lifecycle.runtime.compose); implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.hilt.android); ksp(libs.hilt.compiler); implementation(libs.hilt.navigation.compose)
    implementation(libs.compose.material.icons); implementation(libs.androidx.activity.compose)
    // D144: MapLibre Native; every request it makes goes through TileBridge (tiles.get only, nothing leaves the phone)
    implementation(libs.maplibre.android); implementation(libs.okhttp)
    testImplementation(libs.junit); testImplementation(libs.robolectric); testImplementation(libs.coroutines.test)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.compose.ui.test.junit4); testImplementation(libs.compose.ui.test.manifest)
    testImplementation(libs.roborazzi); testImplementation(libs.roborazzi.compose)
}
