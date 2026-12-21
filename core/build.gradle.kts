import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    api(libs.kotlinx.coroutines.core)
    api(libs.kotlinx.serialization.json)

    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    // the store logic is tested on the JVM against plain SQLite (FTS5 included); the phone uses SQLCipher (see docs/decisions.md)
    testImplementation(libs.sqlite.jdbc)
}

// D429: some of :core's tests read source files as text, not as compiled classes (NoAsciiWordBoundaryTest walks every Kotlin file
// of core/src/main and app/src/main for regex escapes the JVM and the phone read differently). Those files are inputs of the test
// task: without them, a change to app code alone left :core:test up to date (or taken from the build cache in CI), so the check
// never ran on it. A test that comes to read another folder of the project adds it here.
tasks.test {
    for (dir in listOf("core/src/main", "app/src/main")) {
        inputs.files(fileTree(rootDir.resolve(dir)) { include("**/*.kt") })
            .withPropertyName("sourcesReadAsText:$dir")
            .withPathSensitivity(PathSensitivity.RELATIVE)
    }
}
