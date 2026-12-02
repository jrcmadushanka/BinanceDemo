// Plain Kotlin module. No DI annotations here and no java.* imports outside domain/money.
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

// The Konsist tests read the source of every module, so all Kotlin files count as inputs. Otherwise
// an import only change (or a change in another module) would leave :domain:test "up to date" and
// the architecture rules wouldn't run again.
tasks.test {
    inputs.files(
        fileTree(rootDir) {
            include("**/src/**/*.kt")
            exclude("**/build/**")
        },
    ).withPropertyName("konsistSources").withPathSensitivity(PathSensitivity.RELATIVE)
}

// The domain module needs at least 95% line coverage.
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
