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
    testImplementation(libs.konsist)
}

// The Konsist architecture tests read source text across the whole project, so every Kotlin source
// file is a test input. Without this, an import-only change (same bytecode) or a change in another
// module leaves :domain:test "up to date" and the boundary rules never re-run.
tasks.test {
    inputs.files(
        fileTree(rootDir) {
            include("**/src/**/*.kt")
            exclude("**/build/**")
        },
    ).withPropertyName("konsistSources").withPathSensitivity(PathSensitivity.RELATIVE)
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
