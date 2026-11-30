plugins {
    alias(libs.plugins.binancedemo.android.library)
    alias(libs.plugins.binancedemo.hilt)
    alias(libs.plugins.room)
}

android {
    namespace = "com.civdevops.binancedemo.data"
}

// Exported schemas live next to the module that owns the database (spec §8.2).
room {
    schemaDirectory("$projectDir/schemas")
}

dependencies {
    api(projects.domain)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(testFixtures(projects.domain))
    androidTestImplementation(projects.core.testing)
    androidTestImplementation(libs.androidx.room.testing)
}
