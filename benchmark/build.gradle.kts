// Capture timings on a real phone (design-review plan Phase 5.4): drives the
// release-built "profile" app with UiAutomator and reads the CaptureTrace
// slices (rrr:<shot>:take / :process, rrr:stage:<name>) from a system trace.
// Run with a phone connected:
//   ./gradlew :benchmark:connectedProfileAndroidTest
// Results (p50/p90 per metric) land in benchmark/build/outputs/.
plugins {
    alias(libs.plugins.android.test)
}

android {
    namespace = "com.rrrcamera.benchmark"
    compileSdk = 36

    defaultConfig {
        // Trace sections from the app need API 29+ (async slices, profileable).
        minSdk = 29
        targetSdk = 36
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        // Matches the app's "profile" build type: release code, debug-signed.
        create("profile") {
            isDebuggable = true
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }

    targetProjectPath = ":app"
    experimentalProperties["android.experimental.self-instrumenting"] = true

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation(libs.androidx.junit)
    implementation(libs.androidx.benchmark.macro.junit4)
    implementation(libs.androidx.uiautomator)
}

// Only the profile variant makes sense to measure.
androidComponents {
    beforeVariants(selector().all()) { it.enable = it.buildType == "profile" }
}
