plugins {
    `java-test-fixtures`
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

// The manifest schema is shared with tools/package.mjs, so it lives at the repository root.
sourceSets.main { resources.srcDir(rootProject.file("schema")) }

// Shared with the builder. Without this, a change to the examples alone would not run the tests again.
tasks.test { inputs.file(rootProject.file("builder/contract/bridge-examples.json")) }

dependencies {
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.serialization.json)
    implementation(libs.json.schema.validator)
    // The JVM and Android builds of Tink hold the same classes. The app supplies tink-android.
    compileOnly(libs.tink.jvm)

    testFixturesCompileOnly(libs.tink.jvm)
    testImplementation(libs.tink.jvm)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
