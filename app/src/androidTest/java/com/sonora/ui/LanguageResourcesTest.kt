package com.sonora.ui

import android.content.res.Configuration
import androidx.test.platform.app.InstrumentationRegistry
import com.sonora.R
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class LanguageResourcesTest {
    @Test fun packagedResourcesResolveIncludingLegacyIndonesian() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        for ((tag, hint) in mapOf("en" to "Search settings", "in" to "Cari pengaturan",
            "id-ID" to "Cari pengaturan", "id" to "Cari pengaturan", "ja" to "設定を検索",
            "ko" to "설정 검색", "zh-CN" to "搜索设置")) {
            val config = Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) }
            assertEquals(tag, hint, app.createConfigurationContext(config).getString(R.string.search_settings))
        }
    }
}
