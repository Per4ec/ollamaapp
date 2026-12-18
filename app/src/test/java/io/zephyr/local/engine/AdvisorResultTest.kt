package io.zephyr.local.engine

import io.zephyr.local.data.ModelCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdvisorResultTest {

    private val speed = ModelCatalog.byId("llama32-1b")
    private val brain = ModelCatalog.byId("gemma2-2b")
    private val coding = ModelCatalog.byId("qwen25-coder-1.5b")

    @Test
    fun jsonRoundTripKeepsQuantsSpeedsAndNote() {
        val result = AdvisorResult(
            speed = listOf(speed),
            brain = listOf(brain),
            coding = listOf(coding),
            note = "Короткий \"вывод\"\nна русском",
            neural = true,
            threads = 6,
            batch = 512,
            context = 8192,
            apiSpeeds = mapOf(speed.id to 18.5f),
            source = "api"
        )
        val parsed = AdvisorResult.fromJson(result.toJson())
        assertNotNull(parsed)
        assertEquals(listOf(speed.id), parsed!!.speed.map { it.id })
        assertEquals(listOf(brain.id), parsed.brain.map { it.id })
        assertEquals(listOf(coding.id), parsed.coding.map { it.id })
        assertEquals("api", parsed.source)
        assertEquals(18.5f, parsed.apiSpeeds[speed.id] ?: 0f, 0.01f)
        assertTrue(parsed.note.contains("вывод"))
    }

    @Test
    fun oldStringArrayJsonStillParses() {
        val raw = """
            {"speed":["llama32-1b"],"brain":["gemma2-2b"],"coding":["qwen25-coder-1.5b"],
             "note":"old format","neural":false,"threads":4,"batch":512,"context":4096}
        """.trimIndent()
        val parsed = AdvisorResult.fromJson(raw)
        assertNotNull(parsed)
        assertEquals("llama32-1b", parsed!!.speed.first().id)
        assertEquals("qwen25-coder-1.5b", parsed.coding.first().id)
    }

    @Test
    fun unknownIdsAreRejectedInsteadOfInventingModels() {
        val raw = """
            {"speed":[{"id":"made-up-model","quant":"Q4_K_M"}],
             "brain":["gemma2-2b"],"coding":["qwen25-coder-1.5b"]}
        """.trimIndent()
        assertEquals(null, AdvisorResult.fromJson(raw))
    }
}
