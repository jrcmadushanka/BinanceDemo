package com.civdevops.binancedemo.buildlogic

import com.android.build.api.dsl.CommonExtension
import org.gradle.api.JavaVersion

/** Single source of truth for SDK levels and the JVM target (spec §5). */
internal object AndroidSdk {
    const val COMPILE = 37

    /** Compose 1.13 (BOM 2026.11.01) requires 37.1+. AGP 9.3.3 is tested up to 37.1, so stay there. */
    const val COMPILE_MINOR = 1
    const val TARGET = 37
    const val MIN = 26
}

internal val JAVA_VERSION = JavaVersion.VERSION_17

/**
 * Shared Android settings for application and library modules.
 * With AGP 9 built-in Kotlin, `kotlin.compilerOptions.jvmTarget` follows `compileOptions.targetCompatibility`.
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
