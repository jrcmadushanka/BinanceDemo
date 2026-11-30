plugins {
    alias(libs.plugins.binancedemo.android.library)
    alias(libs.plugins.binancedemo.android.compose)
}

android {
    namespace = "com.civdevops.binancedemo.core.designsystem"
}

dependencies {
    // Money types for formatting; the design system never computes money.
    api(projects.domain)

    testImplementation(libs.junit)
}
