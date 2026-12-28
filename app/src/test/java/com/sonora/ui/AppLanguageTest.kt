package com.sonora.ui

import com.sonora.ui.settings.SettingsPage
import com.sonora.ui.settings.searchSettings
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.*
import org.junit.Test
import org.w3c.dom.Element

class AppLanguageTest {
    private val res = File("src/main/res").takeIf { it.isDirectory } ?: File("app/src/main/res")
    private val tags = AppLanguage.entries.map { it.tag }

    @Test fun registryAndFallback() {
        assertEquals(listOf("", "en", "id", "ja", "ko", "zh-CN"), tags)
        assertEquals(tags.size, tags.distinct().size)
        AppLanguage.entries.forEach { language ->
            assertEquals(language, AppLanguage.resolve(language.tag))
            if (language.tag.isNotEmpty()) Locale.Builder().setLanguageTag(language.tag).build()
        }
        assertEquals(AppLanguage.System, AppLanguage.resolve("xx-ZZ"))
        assertEquals(AppLanguage.System, AppLanguage.resolve("zh-TW"))
        for (tag in listOf("id", "in", "in-ID", "id-ID")) assertEquals(AppLanguage.Indonesian, AppLanguage.resolve(tag))
        for (tag in listOf("zh-CN", "zh-rCN")) assertEquals(AppLanguage.Chinese, AppLanguage.resolve(tag))
        for (query in listOf("Language", "Bahasa", "言語", "언어", "语言")) {
            assertTrue(SettingsPage.Language in searchSettings(query))
        }
    }

    private fun elements(file: File): List<Element> {
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement.childNodes
        return (0 until nodes.length).mapNotNull { nodes.item(it) as? Element }
    }

    @Test fun androidLocalesMatchRegistry() {
        assertEquals(tags.drop(1), elements(res.resolve("xml/locales_config.xml")).map { it.getAttribute("android:name") })
    }

    private fun entries(directory: String) = elements(res.resolve("$directory/strings.xml"))
        .filterNot { it.getAttribute("translatable") == "false" }.associateBy { it.getAttribute("name") }

    private fun variants(node: Element): List<String> {
        if (node.tagName == "string") return listOf(node.textContent)
        val items = node.getElementsByTagName("item")
        val forms = (0 until items.length).map { items.item(it) as Element }
        when (node.tagName) {
            "plurals" -> assertTrue(forms.any { it.getAttribute("quantity") == "other" })
            "string-array" -> assertTrue(forms.isNotEmpty())
            else -> error("Unsupported string resource: ${node.tagName}")
        }
        return forms.map { it.textContent }
    }

    private fun placeholders(value: String): List<String> {
        val format = Regex("%[1-9][0-9]*[$][ds]")
        assertFalse(value, '%' in format.replace(value.replace("%%", ""), ""))
        return format.findAll(value).map { it.value }.sorted().toList()
    }

    @Test fun translatedKeysAndIndexedArgumentsMatch() {
        val english = entries("values")
        for (tag in tags.drop(2)) {
            val dir = "values-" + tag.replace("-", "-r")
            val translated = entries(dir)
            assertEquals(dir, english.keys, translated.keys)
            for ((name, source) in english) {
                val target = translated.getValue(name)
                assertEquals(name, source.tagName, target.tagName)
                val originals = variants(source)
                val translations = variants(target)
                val array = source.tagName == "string-array"
                if (array) assertEquals("$dir/$name", originals.size, translations.size)
                for (forms in listOf(originals, translations)) forms.forEachIndexed { index, value ->
                    assertTrue("$dir/$name", value.isNotBlank())
                    val expected = placeholders(originals[if (array) index else 0])
                    assertEquals("$dir/$name", expected, placeholders(value))
                }
            }
        }
    }
}
