plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

// Nothing from Android, so the platform, the online part and plain unit tests can all read the same catalog.
kotlin {
    compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 }
}
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

// The schemas, the catalog and its stand-ins are shared with the builder and tools/package.mjs, so they live at the
// repository root. This module is the only one that packs them, and :core gets them from here.
sourceSets.main { resources.srcDir(rootProject.file("schema")) }

// Shared with the builder. Without this, a change to the examples alone would not run the tests again.
tasks.test { inputs.file(rootProject.file("builder/contract/block-examples.json")) }

dependencies {
    api(libs.kotlinx.serialization.json)
    implementation(libs.json.schema.validator)

    testImplementation(libs.junit)
}
