package com.civdevops.binancedemo.buildlogic

import io.gitlab.arturbosch.detekt.Detekt
import io.gitlab.arturbosch.detekt.DetektCreateBaselineTask
import io.gitlab.arturbosch.detekt.extensions.DetektExtension
import kotlinx.kover.gradle.plugin.dsl.KoverProjectExtension
import org.gradle.api.Project
import org.gradle.api.tasks.testing.Test
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.withType

/**
 * Detekt and Kover for every module. Spotless and the coverage rules are set up once in the root
 * build.
 *
 * Detekt 1.23.x is built with an older Kotlin (`detektKotlin` in the catalog), so its classpath is
 * pinned to that version to stop our newer Kotlin from leaking in.
 */
internal fun Project.configureQuality(android: Boolean) {
    pluginManager.apply(libs.pluginId("detekt"))
    pluginManager.apply(libs.pluginId("kover"))

    // "unit" means debug unit tests on Android modules and the jvm target on plain Kotlin modules.
    // The root project combines them into koverVerifyUnit / koverHtmlReportUnit.
    extensions.configure<KoverProjectExtension> {
        currentProject {
            createVariant("unit") {
                add(if (android) "debug" else "jvm")
            }
        }
    }

    // AGP adds unit test source sets to every Android module, even ones that don't have JVM tests,
    // so we turn off Gradle 9's "no tests discovered" failure for Android modules. Kover still
    // catches missing coverage.
    if (android) {
        tasks.withType<Test>().configureEach { failOnNoDiscoveredTests.set(false) }
    }

    val detektKotlin = libs.version("detektKotlin")
    configurations.matching { it.name == "detekt" }.configureEach {
        resolutionStrategy.eachDependency {
            if (requested.group == "org.jetbrains.kotlin") useVersion(detektKotlin)
        }
    }

    // Detekt uses the Gradle daemon JVM (25) as jvmTarget by default, and detekt 1.23 doesn't
    // accept that.
    tasks.withType<Detekt>().configureEach { jvmTarget = JAVA_VERSION.toString() }
    tasks.withType<DetektCreateBaselineTask>().configureEach { jvmTarget = JAVA_VERSION.toString() }

    extensions.configure<DetektExtension> {
        buildUponDefaultConfig = true
        parallel = true
        config.setFrom(rootProject.file("config/detekt/detekt.yml"))
        source.setFrom(
            "src/main/kotlin",
            "src/main/java",
            "src/test/kotlin",
            "src/test/java",
            "src/androidTest/kotlin",
            "src/androidTest/java",
            "src/testFixtures/kotlin",
        )
    }
}
