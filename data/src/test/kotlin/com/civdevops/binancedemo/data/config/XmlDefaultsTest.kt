package com.civdevops.binancedemo.data.config

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.civdevops.binancedemo.domain.config.AppConfig
import com.civdevops.binancedemo.domain.config.AppConfigParser
import com.civdevops.binancedemo.domain.config.ConfigKeys
import com.civdevops.binancedemo.domain.config.ParsedConfig
import com.civdevops.binancedemo.domain.config.RemoteConfigRepository
import com.civdevops.binancedemo.domain.testing.RecordingCrashReporter
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class XmlDefaultsTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun theShippedDefaults_holdEveryFlag_andNothingElse() {
        assertEquals(ConfigKeys.ALL.toSet(), XmlDefaults.read(context).keys)
    }

    @Test
    fun theShippedDefaults_matchTheBuiltInDefaults_withNoIssues() {
        assertEquals(ParsedConfig(AppConfig(), emptyList()), AppConfigParser.parse(XmlDefaults.read(context)))
    }

    @Test
    fun aBuildWithoutFirebase_usesTheXmlDefaults() = runTest {
        val repo =
            RemoteConfigRepository(
                XmlDefaults.read(context),
                XmlDefaultsConfigSource(),
                backgroundScope,
                RecordingCrashReporter(),
            )

        repo.prepare()

        assertEquals(AppConfig(), repo.config.value)
    }
}
