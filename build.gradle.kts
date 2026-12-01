import kotlinx.kover.gradle.plugin.dsl.CoverageUnit

// Top-level build file. Module conventions live in build-logic/ (binancedemo.* plugins).
plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.hilt) apply false
    alias(libs.plugins.room) apply false
    alias(libs.plugins.google.services) apply false
    alias(libs.plugins.firebase.crashlytics) apply false
    alias(libs.plugins.detekt) apply false
    alias(libs.plugins.spotless)
    alias(libs.plugins.kover)
}

spotless {
    val ktlintVersion = libs.versions.ktlint.get()
    kotlin {
        target("**/*.kt")
        targetExclude("**/build/**")
        ktlint(ktlintVersion)
    }
    kotlinGradle {
        target("**/*.gradle.kts")
        targetExclude("**/build/**")
        ktlint(ktlintVersion)
    }
}

// Aggregated unit-test coverage (spec §11.5): :domain, :data and the ViewModels/presenters in :app.
// :core:designsystem (theme tokens, Composables) is outside the gate's scope.
// Each module defines the "unit" variant in build-logic.
dependencies {
    kover(projects.domain)
    kover(projects.data)
    kover(projects.app)
}

kover {
    currentProject {
        createVariant("unit") {}
    }
    reports {
        filters {
            excludes {
                // The only exclusions allowed by spec §11.5: generated code, Composables,
                // Activity/Application classes, Hilt modules and thin Firebase adapters.
                classes(
                    "*_Factory",
                    "*_Factory\$*",
                    // Hilt @Provides factories: <Module>_Provide<X>Factory
                    "*Module_*Factory",
                    "*Module_*Factory\$*",
                    // Activity/Application classes (inheritedFrom cannot see the Android SDK supertypes)
                    "com.civdevops.binancedemo.MainActivity",
                    "com.civdevops.binancedemo.BinanceDemoApplication",
                    "*_HiltModules*",
                    "*Hilt_*",
                    "hilt_aggregated_deps.*",
                    "dagger.hilt.internal.*",
                    "*_MembersInjector",
                    "*_Impl",
                    "*_Impl\$*",
                    "*\$\$serializer",
                    "*.BuildConfig",
                    "*ComposableSingletons*",
                    // Thin Firebase SDK adapters: their mapping logic lives in tested FirebaseAuthErrors.
                    "com.civdevops.binancedemo.data.auth.FirebaseAuthRepository",
                    "com.civdevops.binancedemo.data.auth.FirebaseAuthRepository\$*",
                    "com.civdevops.binancedemo.data.config.FirebaseConfigSource",
                    "com.civdevops.binancedemo.data.config.FirebaseConfigSource\$*",
                    "com.civdevops.binancedemo.data.crash.CrashlyticsReporter",
                    "com.civdevops.binancedemo.data.push.FcmPushService",
                    "com.civdevops.binancedemo.push.BinanceDemoMessagingService",
                    "com.civdevops.binancedemo.push.Hilt_BinanceDemoMessagingService",
                )
                annotatedBy(
                    "androidx.compose.runtime.Composable",
                    "dagger.Module",
                    "javax.annotation.processing.Generated",
                )
                inheritedFrom(
                    "android.app.Activity",
                    "android.app.Application",
                )
            }
        }
        variant("unit") {
            verify {
                rule("Unit-test line coverage") {
                    minBound(90)
                }
                rule("Unit-test branch coverage") {
                    minBound(85, CoverageUnit.BRANCH)
                }
            }
        }
    }
}
