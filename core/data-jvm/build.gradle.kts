plugins { alias(libs.plugins.kotlin.jvm) }
kotlin { jvmToolchain(21) }
// DSK1: the phone's shared engine sources, compiled for desktop JVM
sourceSets["main"].kotlin.srcDirs("../data/src/main/kotlin", "src/jvm/kotlin")
val jvmTests = file("jvm-tests.txt").readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
// only the listed shared tests are compiled for JVM: copied at build time from core:data, never committed twice
val syncJvmTests by tasks.registering(Sync::class) {
    from("../data/src/test/kotlin") { jvmTests.forEach { include(it) } }
    into(layout.buildDirectory.dir("jvmTests"))
}
sourceSets["test"].kotlin.srcDirs("src/test/kotlin", syncJvmTests)
dependencies {
    api(project(":core:signal")); api(project(":core:network")); api(project(":core:database-jvm"))
    implementation(libs.room.runtime)
    implementation(libs.zxcvbn)
    implementation(libs.dagger) // dagger.Lazy in shared code; the desktop wires the engine with plain Dagger (D152)
    implementation("javax.inject:javax.inject:1")
    implementation(libs.coroutines.core)
    testImplementation(libs.junit); testImplementation(libs.coroutines.test)
}
