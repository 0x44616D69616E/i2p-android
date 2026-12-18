buildscript {
    dependencies {
        // Built-in Kotlin of the Android Gradle plugin uses this compiler version.
        classpath(libs.kotlin.gradle.plugin)
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
}

// Release builds on constrained devices can skip the lint-vital pass; CI always runs it.
if (providers.gradleProperty("suite.skipLintVital").orNull == "true") {
    subprojects {
        tasks.configureEach { if (name.startsWith("lintVital")) enabled = false }
    }
}
