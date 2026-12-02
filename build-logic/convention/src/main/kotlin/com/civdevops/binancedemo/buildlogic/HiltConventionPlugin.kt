package com.civdevops.binancedemo.buildlogic

import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.dependencies

/**
 * Hilt with KSP for Android modules. Don't apply it to `:domain`. Modules with Robolectric Hilt
 * tests also need testImplementation/kspTest for hilt-android-testing.
 */
class HiltConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply(libs.pluginId("ksp"))
        pluginManager.apply(libs.pluginId("hilt"))
        dependencies {
            add("implementation", libs.lib("hilt-android"))
            add("ksp", libs.lib("hilt-compiler"))
            add("androidTestImplementation", libs.lib("hilt-android-testing"))
            add("kspAndroidTest", libs.lib("hilt-compiler"))
        }
    }
}
