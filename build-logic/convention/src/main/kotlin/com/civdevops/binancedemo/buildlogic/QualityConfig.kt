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
 * Detekt + Kover for every module. Spotless and the Kover coverage gates are configured once in
 * the root build.
 *
 * Detekt 1.23.x is compiled against an older Kotlin (`detektKotlin` in the catalog); its own
 * classpath is pinned to that version so the project's newer Kotlin does not leak into it.
 */
internal fun Project.configureQuality(android: Boolean) {
    pluginManager.apply(libs.pluginId("detekt"))
    pluginManager.apply(libs.pluginId("kover"))

    // "unit" = debug unit tests on Android modules, the jvm target on pure Kotlin modules.
    // The root project aggregates it into koverVerifyUnit / koverHtmlReportUnit.
    extensions.configure<KoverProjectExtension> {
        currentProject {
            createVariant("unit") {
                add(if (android) "debug" else "jvm")
            }
        }
    }

    // AGP registers unit-test source sets for every Android module. Modules legitimately have no
    // JVM tests until their phase lands (e.g. :data before Phase 2), so Gradle 9's "no tests
    // discovered" failure is off for Android modules only. The Kover gate still catches gaps.
    if (android) {
        tasks.withType<Test>().configureEach { failOnNoDiscoveredTests.set(false) }
    }

    val detektKotlin = libs.version("detektKotlin")
    configurations.matching { it.name == "detekt" }.configureEach {
        resolutionStrategy.eachDependency {
            if (requested.group == "org.jetbrains.kotlin") useVersion(detektKotlin)
        }
    }

    // Detekt defaults its jvmTarget to the Gradle daemon JVM (25), which detekt 1.23 rejects.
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
