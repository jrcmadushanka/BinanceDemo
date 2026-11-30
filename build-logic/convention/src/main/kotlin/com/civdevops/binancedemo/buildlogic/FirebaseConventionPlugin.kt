package com.civdevops.binancedemo.buildlogic

import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import com.android.build.api.variant.BuildConfigField
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure

/**
 * Optional Firebase (spec §9.6). The google-services and Crashlytics plugins are applied only when
 * `app/google-services.json` exists, so a clean clone builds and runs in demo-only mode.
 * Exposes `BuildConfig.FIREBASE_ENABLED` for the Hilt bindings that pick Firebase or NoOp adapters.
 */
class FirebaseConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        val enabled = file("google-services.json").exists()
        if (enabled) {
            pluginManager.apply(libs.pluginId("google-services"))
            pluginManager.apply(libs.pluginId("firebase-crashlytics"))
        } else {
            logger.lifecycle("BinanceDemo: app/google-services.json not found, building without Firebase.")
        }

        extensions.configure<ApplicationExtension> {
            buildFeatures.buildConfig = true
        }
        extensions.configure<ApplicationAndroidComponentsExtension> {
            onVariants { variant ->
                variant.buildConfigFields?.put(
                    "FIREBASE_ENABLED",
                    BuildConfigField(
                        type = "boolean",
                        value = enabled.toString(),
                        comment = "True when app/google-services.json was present at build time",
                    ),
                )
            }
        }
    }
}
