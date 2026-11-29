plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.ksp)
}
kotlin { jvmToolchain(21) }
// DSK1: the phone's shared database sources, compiled for desktop JVM; plus JVM-only glue in src/jvm/kotlin
sourceSets["main"].kotlin.srcDirs("../database/src/main/kotlin", "src/jvm/kotlin")
// Room reads the old schemas to generate the auto-migrations and writes the current one back: work on a copy in
// build/, so this module never touches the phone's core/database/schemas
val roomSchemas = layout.buildDirectory.dir("schemas")
val copyRoomSchemas by tasks.registering(Sync::class) {
    from("../database/schemas")
    into(roomSchemas)
}
tasks.matching { it.name.startsWith("ksp") }.configureEach { dependsOn(copyRoomSchemas) }
ksp {
    arg("room.schemaLocation", roomSchemas.get().asFile.path)
    arg("room.generateKotlin", "true")
}
dependencies {
    implementation(libs.room.runtime)
    ksp(libs.room.compiler)
    implementation(libs.sqlite.bundled)
    implementation(libs.coroutines.core)
    implementation("javax.inject:javax.inject:1")
    testImplementation(libs.junit)
}
