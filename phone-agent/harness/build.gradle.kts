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
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.serialization.json)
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
