// Pure Kotlin. KMP-readiness rules (spec §4.4): no DI annotations, no java.* outside domain/money.
plugins {
    alias(libs.plugins.binancedemo.jvm.library)
    `java-test-fixtures`
}

dependencies {
    api(libs.kotlinx.coroutines.core)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
    testImplementation(libs.kotest.property)
}

// Spec §11.5: :domain alone must reach 95% line coverage.
kover {
    reports {
        variant("unit") {
            verify {
                rule("Domain line coverage") {
                    minBound(95)
                }
            }
        }
    }
}
