import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    `kotlin-dsl`
}

group = "com.civdevops.binancedemo.buildlogic"

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    compileOnly(libs.android.gradlePlugin)
    compileOnly(libs.kotlin.gradlePlugin)
    compileOnly(libs.compose.gradlePlugin)
    compileOnly(libs.ksp.gradlePlugin)
    compileOnly(libs.detekt.gradlePlugin)
    compileOnly(libs.kover.gradlePlugin)
}

gradlePlugin {
    plugins {
        register("androidApplication") {
            id = libs.plugins.binancedemo.android.application.get().pluginId
            implementationClass = "com.civdevops.binancedemo.buildlogic.AndroidApplicationConventionPlugin"
        }
        register("androidLibrary") {
            id = libs.plugins.binancedemo.android.library.get().pluginId
            implementationClass = "com.civdevops.binancedemo.buildlogic.AndroidLibraryConventionPlugin"
        }
        register("androidCompose") {
            id = libs.plugins.binancedemo.android.compose.get().pluginId
            implementationClass = "com.civdevops.binancedemo.buildlogic.AndroidComposeConventionPlugin"
        }
        register("jvmLibrary") {
            id = libs.plugins.binancedemo.jvm.library.get().pluginId
            implementationClass = "com.civdevops.binancedemo.buildlogic.JvmLibraryConventionPlugin"
        }
        register("hilt") {
            id = libs.plugins.binancedemo.hilt.get().pluginId
            implementationClass = "com.civdevops.binancedemo.buildlogic.HiltConventionPlugin"
        }
        register("firebase") {
            id = libs.plugins.binancedemo.firebase.get().pluginId
            implementationClass = "com.civdevops.binancedemo.buildlogic.FirebaseConventionPlugin"
        }
    }
}
