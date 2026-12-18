import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

val versionProps = Properties().apply { rootProject.file("version.properties").inputStream().use { load(it) } }
val versionLabel: String = versionProps.getProperty("versionName")
// Screenshot tests render every screen on the JVM. They run only when requested with -Psuite.screenshots=true.
val screenshots = providers.gradleProperty("suite.screenshots").orNull == "true"
val versionNumber: Int = versionLabel.split('.').map { it.toInt() }.let { (major, minor, patch) -> major * 1_000_000 + minor * 1_000 + patch }

android {
    namespace = "org.hush.messenger"
    compileSdk { version = release(37) { minorApiLevel = 0 } }
    defaultConfig {
        applicationId = "org.hush.messenger"
        minSdk = 29
        targetSdk = 35
        versionCode = versionNumber
        versionName = versionLabel
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64") }
    }
    androidResources {
        // The interface is English only; drop library translations so system strings match.
        localeFilters += listOf("en")
    }
    buildFeatures {
        buildConfig = true
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging {
        jniLibs { useLegacyPackaging = true }
        resources { excludes += setOf("META-INF/*.version", "META-INF/**/LICENSE*", "META-INF/versions/9/OSGI-INF/MANIFEST.MF", "DebugProbesKt.bin", "kotlin-tooling-metadata.json") }
    }
    if (screenshots) {
        testOptions { unitTests.isIncludeAndroidResources = true }
        sourceSets.getByName("test").kotlin.srcDir("src/screenshot/kotlin")
    }
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

dependencies {
    implementation(project(":core"))
    implementation(project(":design"))
    implementation(project(":router-binary"))
    implementation(project(":scanner"))
    implementation(libs.bouncycastle)
    testImplementation(libs.junit)
    testImplementation(libs.bouncycastle.pkix)
    if (screenshots) testImplementation(libs.robolectric)
    if (screenshots) testImplementation(libs.zxing)
}

if (screenshots) {
    tasks.withType<Test>().configureEach {
        providers.gradleProperty("suite.robolectricRepo").orNull?.let { systemProperty("robolectric.dependency.repo.url", it) }
    }
}
