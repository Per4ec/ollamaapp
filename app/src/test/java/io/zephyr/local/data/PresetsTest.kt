package io.zephyr.local.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PresetsTest {

    // ------------------------------------------------------ response presets

    @Test
    fun builtInPresetIdsAreUniqueAndDefaultExists() {
        val ids = Presets.all.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(Presets.all.size >= 5)
        assertEquals("standard", Presets.defaultId)
        assertTrue(ids.contains(Presets.defaultId))
        listOf("standard", "brief", "code", "creative", "analyst").forEach { id ->
            assertEquals(id, Presets.byId(id).id)
        }
    }

    @Test
    fun builtInPresetsHaveTitlesAndToolFriendlyAddons() {
        assertTrue(Presets.all.all { it.title.isNotBlank() && it.subtitle.isNotBlank() && it.iconKey.isNotBlank() })
        assertEquals("", Presets.byId("standard").systemPromptAddon)
        Presets.all.filter { it.id != "standard" }.forEach { preset ->
            assertTrue(preset.id, preset.systemPromptAddon.isNotBlank())
            val lower = preset.systemPromptAddon.lowercase()
            assertFalse(preset.id, lower.contains("не вызывай"))
            assertFalse(preset.id, lower.contains("без инструментов"))
            assertFalse(preset.id, lower.contains("не думай"))
        }
    }

    @Test
    fun builtInPresetSamplingValuesAreWithinValidRanges() {
        Presets.all.forEach { preset ->
            preset.temperature?.let {
                assertTrue(preset.id, it in 0.1f..1.2f)
            }
            preset.topP?.let {
                assertTrue(preset.id, it in 0f..1f)
            }
            preset.repeatPenalty?.let {
                assertTrue(preset.id, it > 0f)
            }
        }
        val creative = Presets.byId("creative").temperature!!
        assertTrue(creative in 0.9f..1.0f)
        val code = Presets.byId("code").temperature!!
        assertTrue(code in 0.2f..0.3f)
        val analyst = Presets.byId("analyst").temperature!!
        assertTrue(analyst in 0.2f..0.4f)
        val brief = Presets.byId("brief").temperature!!
        assertTrue(brief < 0.7f)
    }

    @Test
    fun presetLookupFallsBackToStandard() {
        val standard = Presets.byId("standard")
        assertNotEquals(null, standard)
        assertEquals(standard, Presets.byId(null))
        assertEquals(standard, Presets.byId(""))
        assertEquals(standard, Presets.byId("does-not-exist"))
    }

    @Test
    fun effectiveSamplingAppliesOverridesAndClamps() {
        val standard = Presets.byId("standard")
        val base = Presets.effectiveSampling(standard, 0.7f)
        assertEquals(0.7f, base.temperature, 0.0001f)
        assertEquals(0.95f, base.topP, 0.0001f)
        assertEquals(1.1f, base.repeatPenalty, 0.0001f)

        assertEquals(1.2f, Presets.effectiveSampling(standard, 5f).temperature, 0.0001f)
        assertEquals(0.1f, Presets.effectiveSampling(standard, -1f).temperature, 0.0001f)
        assertEquals(0.7f, Presets.effectiveSampling(standard, Float.NaN).temperature, 0.0001f)

        assertEquals(0.4f, Presets.effectiveSampling("brief", 0.9f).temperature, 0.0001f)
        assertEquals(0.95f, Presets.effectiveSampling("creative", 0.2f).temperature, 0.0001f)

        val weird = ResponsePreset(
            id = "weird",
            title = "t",
            subtitle = "s",
            iconKey = "i",
            systemPromptAddon = "",
            temperature = 9f,
            topP = 2f,
            repeatPenalty = 0f
        )
        val resolved = Presets.effectiveSampling(weird, 0.7f)
        assertEquals(1.2f, resolved.temperature, 0.0001f)
        assertEquals(1f, resolved.topP, 0.0001f)
        assertEquals(1.1f, resolved.repeatPenalty, 0.0001f)

        val nanOverride = weird.copy(temperature = Float.NaN, topP = Float.NaN, repeatPenalty = Float.NaN)
        val safe = Presets.effectiveSampling(nanOverride, 0.7f)
        assertEquals(0.7f, safe.temperature, 0.0001f)
        assertEquals(0.95f, safe.topP, 0.0001f)
        assertEquals(1.1f, safe.repeatPenalty, 0.0001f)
    }

    // ---------------------------------------------------------------- themes

    @Test
    fun appThemesHaveStableIdsAndRussianLabels() {
        val ids = AppThemes.all.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertEquals(setOf("oled", "midnight", "light", "warm"), ids.toSet())
        assertEquals("oled", AppThemes.OLED)
        assertEquals("midnight", AppThemes.MIDNIGHT)
        assertEquals("light", AppThemes.LIGHT)
        assertEquals("warm", AppThemes.WARM)
        assertTrue(AppThemes.all.all { it.title.isNotBlank() && it.subtitle.isNotBlank() })
        assertEquals(AppThemes.OLED, AppThemes.DEFAULT_ID)
    }

    @Test
    fun themeCoercionFallsBackToOled() {
        AppThemes.all.forEach { theme ->
            assertEquals(theme.id, AppThemes.coerce(theme.id))
            assertEquals(theme.id, AppThemes.byId(theme.id).id)
        }
        listOf(null, "", "  ", "dark", "AMOLED", "unknown").forEach { raw ->
            assertEquals(AppThemes.OLED, AppThemes.coerce(raw))
            assertEquals(AppThemes.OLED, AppThemes.byId(raw).id)
        }
    }

    // ------------------------------------------------------- prompt templates

    @Test
    fun builtInPromptTemplatesAreValidAndUnique() {
        val builtin = PromptTemplates.builtin
        assertTrue(builtin.size >= 6)
        val ids = builtin.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        builtin.forEach { template ->
            assertTrue(template.builtin)
            assertTrue(template.id.isNotBlank())
            assertTrue(template.title.isNotBlank())
            assertTrue(template.description.isNotBlank())
            assertTrue(template.iconKey.isNotBlank())
            assertTrue(template.prompt.isNotBlank())
            assertFalse(template.id.startsWith(PromptTemplates.CUSTOM_ID_PREFIX))
        }
        listOf("translator", "code_review", "explain_simple", "summarize", "socratic_teacher", "text_editor")
            .forEach { id -> assertTrue(builtin.any { it.id == id }) }
    }

    @Test
    fun customTemplateIdFormatIsStableAndUnique() {
        val a = PromptTemplates.newCustomId()
        val b = PromptTemplates.newCustomId()
        assertTrue(a.startsWith("custom_"))
        assertTrue(b.startsWith("custom_"))
        assertTrue(a.removePrefix("custom_").isNotBlank())
        assertNotEquals(a, b)
    }

    @Test
    fun promptTemplateJsonRoundTrip() {
        val custom = listOf(
            PromptTemplate(
                id = "custom_1",
                title = "Мой шаблон",
                description = "Описание с \"кавычками\"",
                iconKey = "custom",
                prompt = "Строка 1\nСтрока 2 — с тире и эмодзи ✨",
                builtin = false
            ),
            PromptTemplate(
                id = "custom_2",
                title = "Second",
                description = "",
                iconKey = "custom",
                prompt = "Ответь кратко.",
                builtin = false
            )
        )
        val encoded = PromptTemplates.encodeCustom(custom)
        assertEquals(custom, PromptTemplates.decodeCustom(encoded))
        assertTrue(PromptTemplates.decodeCustom(null).isEmpty())
        assertTrue(PromptTemplates.decodeCustom("").isEmpty())
        assertTrue(PromptTemplates.decodeCustom("   ").isEmpty())
    }

    @Test
    fun corruptPromptTemplateJsonYieldsEmptyList() {
        listOf(
            "{",
            "not json at all",
            "{}",
            "\"string\"",
            "123",
            "[1,2,3]",
            "[{\"id\":\"x\"}]",
            "[{\"id\":\"custom_1\",\"title\":\"t\",\"description\":\"d\",\"iconKey\":\"k\",\"prompt\":\"p\""
        ).forEach { raw ->
            assertTrue("must be empty for: $raw", PromptTemplates.decodeCustom(raw).isEmpty())
        }
    }

    @Test
    fun decodeIgnoresUnknownKeysAndSanitizesEntries() {
        val raw = """
            [
              {"id":"custom_ok","title":" Ок ","description":"d","iconKey":"","prompt":"p",
               "builtin":false,"unknownField":42,"nested":{"a":1}},
              {"id":"translator","title":"Коллизия","description":"","iconKey":"x","prompt":"p","builtin":false},
              {"id":"custom_ok","title":"Ок 2","description":"d2","iconKey":"custom","prompt":"p2","builtin":true},
              {"id":"custom_bad","title":"   ","description":"","iconKey":"x","prompt":"p","builtin":false}
            ]
        """.trimIndent()
        val decoded = PromptTemplates.decodeCustom(raw)
        assertEquals(1, decoded.size)
        val only = decoded.single()
        assertEquals("custom_ok", only.id)
        assertEquals("Ок 2", only.title)
        assertEquals("p2", only.prompt)
        assertFalse(only.builtin)
        assertEquals("custom", only.iconKey)
    }

    @Test
    fun sanitizeTruncatesPromptAndCapsCustomCount() {
        val longPrompt = "а".repeat(PromptTemplates.MAX_PROMPT_CHARS + 500)
        val truncated = PromptTemplates.sanitizeCustom(
            listOf(PromptTemplate("custom_long", "T", "D", "custom", longPrompt))
        )
        assertEquals(PromptTemplates.MAX_PROMPT_CHARS, truncated.single().prompt.length)

        val many = (1..(PromptTemplates.MAX_CUSTOM_TEMPLATES + 10)).map { index ->
            PromptTemplate("custom_$index", "T$index", "", "custom", "p$index")
        }
        val capped = PromptTemplates.sanitizeCustom(many)
        assertEquals(PromptTemplates.MAX_CUSTOM_TEMPLATES, capped.size)
        assertEquals("custom_11", capped.first().id)
        assertEquals("custom_${PromptTemplates.MAX_CUSTOM_TEMPLATES + 10}", capped.last().id)
        assertTrue(capped.all { !it.builtin })
        assertNotNull(capped.first().prompt)
    }
}
