plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "org.i2pandroid.core"
    compileSdk { version = release(37) { minorApiLevel = 0 } }
    defaultConfig {
        minSdk = 29
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    testOptions { unitTests.isReturnDefaultValues = true }
}

dependencies {
    api(libs.coroutines.android)
    testImplementation(libs.junit)
}
