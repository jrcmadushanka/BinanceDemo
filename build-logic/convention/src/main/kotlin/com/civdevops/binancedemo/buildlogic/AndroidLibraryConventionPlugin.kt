package com.civdevops.binancedemo.buildlogic

import com.android.build.api.dsl.LibraryExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure

class AndroidLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply(libs.pluginId("android-library"))
        extensions.configure<LibraryExtension> {
            configureAndroidCommon()
            testOptions.targetSdk = AndroidSdk.TARGET
            lint.targetSdk = AndroidSdk.TARGET
        }
        configureQuality(android = true)
    }
}
