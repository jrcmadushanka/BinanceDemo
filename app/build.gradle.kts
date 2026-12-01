import java.util.Properties

plugins {
    alias(libs.plugins.binancedemo.android.application)
    alias(libs.plugins.binancedemo.android.compose)
    alias(libs.plugins.binancedemo.hilt)
    alias(libs.plugins.binancedemo.firebase)
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "com.civdevops.binancedemo"

    defaultConfig {
        applicationId = "com.civdevops.binancedemo"
        versionCode = 1
        versionName = "1.0.0"
        testInstrumentationRunner = "com.civdevops.binancedemo.core.testing.HiltTestRunner"
    }

    // Release signing (spec §9.5): from the gitignored keystore.properties when it exists (the owner's
    // machine, or CI from secrets). Without it, release is signed with the debug key so a clean clone
    // can still build and install it; that APK is for local testing only, never distributed.
    val keystoreFile = rootProject.file("keystore.properties")
    if (keystoreFile.exists()) {
        val keystore = Properties().apply { keystoreFile.inputStream().use(::load) }
        signingConfigs.create("release") {
            storeFile = rootProject.file(keystore.getProperty("storeFile"))
            storePassword = keystore.getProperty("storePassword")
            keyAlias = keystore.getProperty("keyAlias")
            keyPassword = keystore.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            // R8 full mode (the AGP 9 default), resource shrinking and proguard-android-optimize.txt.
            optimization {
                enable = true
            }
            proguardFiles("proguard-rules.pro")
            isDebuggable = false
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    // UI scenario tests (spec §11.3) run twice: on Robolectric (unit gate) and on a device.
    sourceSets {
        getByName("test").kotlin.directories += "src/sharedTest/kotlin"
        getByName("androidTest").kotlin.directories += "src/sharedTest/kotlin"
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}

dependencies {
    implementation(projects.domain)
    implementation(projects.data)
    implementation(projects.core.designsystem)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.viewmodel.navigation3)
    implementation(libs.androidx.navigation3.runtime)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.androidx.hilt.lifecycle.viewmodel.compose)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.googleid)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)

    testImplementation(projects.core.testing)
    testImplementation(libs.robolectric)
    testImplementation(libs.hilt.android.testing)
    kspTest(libs.hilt.compiler)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.androidx.room.runtime)
    testImplementation(libs.androidx.datastore.preferences)

    androidTestImplementation(projects.core.testing)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.room.runtime)
    androidTestImplementation(libs.androidx.datastore.preferences)
}
