plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "org.i2pandroid.router"
    compileSdk { version = release(37) { minorApiLevel = 0 } }
    defaultConfig { minSdk = 29 }
}
