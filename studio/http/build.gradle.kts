// Kept apart from the rest, because OkHttp's Android build asks for the INTERNET permission. Only the app that
// may use the internet can include this. The platform app must not, and its build fails if it does.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 }
}
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

// Also run on Android by :studio, because its TLS is a different implementation.
sourceSets.test { kotlin.srcDir("src/sharedTest/kotlin") }

dependencies {
    api(project(":studio:connection"))
    implementation(libs.okhttp)
    implementation(libs.okhttp.sse)

    testImplementation(libs.json.schema.validator)
    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.okhttp.tls)
}

tasks.test {
    // The builder and Studio test against the same examples.
    val contract = rootProject.layout.projectDirectory.dir("builder/contract/studio-api")
    inputs.files(contract.asFileTree).withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("studio.contract", contract.asFile.path)
}
