// Shared test infrastructure: Hilt test runner, coroutine rules, fakes (spec §4.1).
plugins {
    alias(libs.plugins.binancedemo.android.library)
}

android {
    namespace = "com.civdevops.binancedemo.core.testing"
}

dependencies {
    api(projects.domain)
    api(testFixtures(projects.domain))
    api(libs.junit)
    api(libs.kotlinx.coroutines.test)
    api(libs.turbine)
    api(libs.androidx.test.runner)
    api(libs.androidx.test.ext.junit)
    api(libs.hilt.android.testing)
}
