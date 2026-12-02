plugins {
    alias(libs.plugins.binancedemo.android.library)
    alias(libs.plugins.binancedemo.android.compose)
}

android {
    namespace = "com.civdevops.binancedemo.core.designsystem"
}

dependencies {
    // Only for the money types when formatting. The design system never does money math.
    api(projects.domain)

    testImplementation(libs.junit)
}
