package com.civdevops.binancedemo.buildlogic

import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import com.android.build.api.variant.BuildConfigField
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure

/**
 * Firebase is optional. The google-services and Crashlytics plugins are only applied when
 * `app/google-services.json` exists, so a fresh clone still builds and runs in demo mode. Adds
 * `BuildConfig.FIREBASE_ENABLED` so Hilt can pick the Firebase or no-op adapters.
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
