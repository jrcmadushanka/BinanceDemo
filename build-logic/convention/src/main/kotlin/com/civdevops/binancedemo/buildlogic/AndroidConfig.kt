package com.civdevops.binancedemo.buildlogic

import com.android.build.api.dsl.CommonExtension
import org.gradle.api.JavaVersion

/** SDK levels and JVM target, all in one place. */
internal object AndroidSdk {
    const val COMPILE = 37

    /** Compose 1.13 (BOM 2026.11.01) needs 37.1+. AGP 9.3.3 is only tested up to 37.1 so we stay there. */
    const val COMPILE_MINOR = 1
    const val TARGET = 37
    const val MIN = 26
}

internal val JAVA_VERSION = JavaVersion.VERSION_17

/**
 * Android settings shared by app and library modules. With AGP 9's built-in Kotlin,
 * `kotlin.compilerOptions.jvmTarget` follows `compileOptions.targetCompatibility`.
 */
internal fun CommonExtension.configureAndroidCommon() {
    compileSdk {
        version = release(AndroidSdk.COMPILE) {
            minorApiLevel = AndroidSdk.COMPILE_MINOR
        }
    }
    defaultConfig.apply {
        minSdk = AndroidSdk.MIN
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions.apply {
        sourceCompatibility = JAVA_VERSION
        targetCompatibility = JAVA_VERSION
    }
    testOptions.apply {
        unitTests.isReturnDefaultValues = true
        unitTests.isIncludeAndroidResources = true
    }
    lint.apply {
        abortOnError = true
        warningsAsErrors = false
    }
}
