plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

// Nothing from Android and no model runtime, so the same code runs on a phone and on a laptop.
kotlin {
    compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 }
}
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    api(project(":core"))
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.serialization.json)
    testImplementation(testFixtures(project(":core")))
    testImplementation(libs.tink.jvm)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

// Recorded calls through the checks. Used by phone-agent/eval/replay_checks.py.
tasks.register<JavaExec>("replayChecks") {
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "dev.miniapp.harness.ReplayChecksKt"
    args(providers.gradleProperty("today").getOrElse("2026-12-16"))
    standardInput = System.`in`
}

// A real model on a laptop. Used by phone-agent/eval/run_harness.py.
tasks.register<JavaExec>("runRequests") {
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "dev.miniapp.harness.RunRequestsKt"
    args(
        providers.gradleProperty("today").getOrElse("2026-12-16"),
        providers.gradleProperty("server").getOrElse(""),
        providers.gradleProperty("think").getOrElse("false"),
    )
    standardInput = System.`in`
}

// Whole conversations with the real gateway. Used by phone-agent/eval/run_tasks.py.
tasks.register<JavaExec>("runTasks") {
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "dev.miniapp.harness.RunTasksKt"
    args(
        providers.gradleProperty("today").getOrElse("2026-12-16"),
        providers.gradleProperty("server").getOrElse(""),
        providers.gradleProperty("think").getOrElse("true"),
        providers.gradleProperty("way").getOrElse(""),
    )
    standardInput = System.`in`
}

// This search beside the one in Python, on all development requests. See PythonSearch.kt.
tasks.register<JavaExec>("compareSearch") {
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "dev.miniapp.harness.search.PythonSearchKt"
    maxHeapSize = "3g"
    args(providers.gradleProperty("golden").getOrElse(""))
}
