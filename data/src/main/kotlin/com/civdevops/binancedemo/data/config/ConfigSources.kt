package com.civdevops.binancedemo.data.config

import android.content.Context
import com.civdevops.binancedemo.data.R
import com.civdevops.binancedemo.domain.config.ConfigSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.xmlpull.v1.XmlPullParser

/** Reads `res/xml/remote_config_defaults.xml` (`<entry><key/><value/></entry>`) into raw values. */
object XmlDefaults {

    fun read(context: Context): Map<String, String> {
        val parser = context.resources.getXml(R.xml.remote_config_defaults)
        return try {
            read(parser)
        } finally {
            parser.close()
        }
    }

    fun read(parser: XmlPullParser): Map<String, String> {
        val values = linkedMapOf<String, String>()
        var key: String? = null
        var value: String? = null
        var tag: String? = null
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            when (parser.eventType) {
                XmlPullParser.START_TAG -> {
                    tag = parser.name
                    if (tag == ENTRY) {
                        key = null
                        value = null
                    }
                }

                XmlPullParser.TEXT -> when (tag) {
                    KEY -> key = parser.text.trim()
                    VALUE -> value = parser.text.trim()
                }

                XmlPullParser.END_TAG -> {
                    if (parser.name == ENTRY && key != null) values[key] = value.orEmpty()
                    tag = null
                }
            }
        }
        return values
    }

    private const val ENTRY = "entry"
    private const val KEY = "key"
    private const val VALUE = "value"
}

/** Builds without Firebase (spec §9.6): nothing remote is ever activated, so the XML defaults apply. */
class XmlDefaultsConfigSource : ConfigSource {
    private val state = MutableStateFlow<Map<String, String>>(emptyMap())
    override val activated: StateFlow<Map<String, String>> = state.asStateFlow()

    override suspend fun activateCached() = Unit

    override suspend fun fetchAndActivate() = Unit
}
