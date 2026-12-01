plugins { alias(libs.plugins.kotlin.jvm) }
kotlin { jvmToolchain(21) }
dependencies {
    api(project(":core:crypto"))
    api(libs.okhttp)
    api(libs.coroutines.core)
    testImplementation(libs.junit); testImplementation(libs.coroutines.test)
    testImplementation(libs.okhttp.tls); testImplementation(libs.mockwebserver3)
    testImplementation(libs.conscrypt.openjdk) // D164: the desktop's TLS engine
}

// D164: the frame guard's transport tests again in their own JVM with Conscrypt as the first provider, as the desktop
// runs (otter-desktop DesktopTls.install()), so the guard is proven on both TLS stacks.
val conscryptTest by tasks.registering(Test::class) {
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    filter { includeTestsMatching("*GuardedTransportTest") }
    systemProperty("otter.conscrypt", "true")
    testLogging { showStandardStreams = true }
}
tasks.test { finalizedBy(conscryptTest) }
