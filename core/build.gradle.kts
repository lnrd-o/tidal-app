plugins { alias(libs.plugins.kotlin.jvm) }
kotlin { jvmToolchain(21) }
dependencies {
    implementation(libs.okhttp)
    implementation(libs.coroutines.core)
    compileOnly(libs.json)
    testImplementation(libs.json)
    testImplementation(libs.junit)
    testImplementation(libs.mockwebserver)
    testImplementation(libs.coroutines.test)
}
// The objects that the mixer makes are counted in a run of their own: the compiler must not take away one that a phone would make, and that makes everything else slow.
val audioThreadTest by tasks.registering(Test::class) {
    description = "Checks that the audio thread asks for no memory."
    group = "verification"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    jvmArgs("-XX:-DoEscapeAnalysis")
    filter { includeTestsMatching("*AudioThreadTest") }
    testLogging { events("failed", "skipped") }
}
tasks.test {
    dependsOn(audioThreadTest)
    exclude("**/AudioThreadTest*")
    maxParallelForks = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 3)
    testLogging { events("failed", "skipped") }
}
