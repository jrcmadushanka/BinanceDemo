plugins {
    alias(libs.plugins.binancedemo.android.application)
    alias(libs.plugins.binancedemo.android.compose)
    alias(libs.plugins.binancedemo.hilt)
    alias(libs.plugins.binancedemo.firebase)
}

android {
    namespace = "com.civdevops.binancedemo"

    defaultConfig {
        applicationId = "com.civdevops.binancedemo"
        versionCode = 1
        versionName = "1.0.0"
        testInstrumentationRunner = "com.civdevops.binancedemo.core.testing.HiltTestRunner"
    }

    buildTypes {
        release {
            // R8 full mode, keep rules and signing arrive in Phase 6 (spec §9.5).
            optimization {
                enable = false
            }
        }
    }
}

dependencies {
    implementation(projects.domain)
    implementation(projects.data)
    implementation(projects.core.designsystem)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)

    testImplementation(libs.junit)
    androidTestImplementation(projects.core.testing)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.room.runtime)
}
