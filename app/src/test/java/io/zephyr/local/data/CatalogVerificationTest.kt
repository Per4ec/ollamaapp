package io.zephyr.local.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Guards the fixes for the "invented quantisation" bug: every option shown in
 * the store must be a real GGUF file verified against the Hugging Face API, and
 * the automatic picker must never fall back to a non-existent file.
 */
class CatalogVerificationTest {

    private fun phone(ramGb: Int) = HardwareProfile(
        manufacturer = "Test",
        model = "Phone",
        soc = "Snapdragon 8 Gen 2",
        socManufacturer = "Qualcomm",
        hardware = "qcom",
        board = "board",
        totalRamBytes = ramGb * 1_073_741_824L,
        availRamBytes = ramGb * 512L * 1024 * 1024,
        cores = 8,
        abi = "arm64-v8a",
        sdkInt = 34,
        gpu = "Adreno"
    )

    @Test
    fun everyModelExposesOnlyVerifiedQuantFiles() {
        ModelCatalog.all.forEach { spec ->
            val options = spec.quantOptions
            assertTrue("${spec.id}: no verified quants", options.isNotEmpty())
            assertTrue("${spec.id}: catalogue quant is not verified", spec.hasQuant(spec.quant))
            options.forEach { quant ->
                assertTrue("${spec.id}/${quant.label}: bad size", quant.sizeBytes > 64L * 1024 * 1024)
                assertTrue("${spec.id}/${quant.label}: not a GGUF", quant.file.endsWith(".gguf"))
            }
            assertTrue("${spec.id}: duplicate quant labels",
                options.map { it.label }.distinct().size == options.size)
        }
    }

    @Test
    fun autoQuantNeverReturnsAFakeFile() {
        listOf(4, 8, 12, 16).forEach { ram ->
            val hw = phone(ram)
            ModelCatalog.all.forEach { spec ->
                val label = PerformanceModel.autoQuant(spec, hw)
                assertTrue("${spec.id} auto quant $label is not in the repository", spec.hasQuant(label))
                assertTrue(PerformanceModel.fit(spec, hw).spec.file.endsWith(".gguf"))
            }
        }
    }

    @Test
    fun starterIsAlwaysTheVerifiedQ4KMModel() {
        val starter = ModelCatalog.starter
        assertTrue(starter.hasQuant("Q4_K_M"))
        assertTrue(starter.linkAt("Q4_K_M").startsWith("https://huggingface.co/"))
        assertEquals(starter.file, starter.withQuant("Q4_K_M").file)
    }

    @Test
    fun predictedSpeedIsRealisticForPhones() {
        val hw = phone(8)
        val small = PerformanceModel.fit(ModelCatalog.byId("qwen25-0.5b"), hw)
        val sevenB = PerformanceModel.fit(ModelCatalog.byId("qwen25-7b"), hw)
        assertTrue("small model forecast is too optimistic: ${small.tokPerSec}", small.tokPerSec in 3f..20f)
        assertTrue("7B forecast is too optimistic: ${sevenB.tokPerSec}", sevenB.tokPerSec < 8f)
    }

    @Test
    fun uncensoredHintIsAlwaysARealCatalogueModel() {
        ModelCatalog.all.forEach { spec ->
            val hint = ModelCatalog.nearestUncensoredAlternative(spec)
            if (hint != null) {
                assertNotNull(ModelCatalog.find(hint.id))
                assertTrue(hint.uncensored)
                assertTrue(hint.hasQuant("Q4_K_M"))
            }
        }
        val qwen = ModelCatalog.byId("qwen25-1.5b")
        assertTrue(ModelCatalog.uncensoredAlternative(qwen)?.uncensored == true)
    }

    @Test
    fun modelsWithoutUncensoredVariantAreMarkedInsteadOfInvented() {
        // A censored model with no explicit abliterated sibling must not claim one.
        val noSibling = ModelCatalog.all.first { spec ->
            !spec.uncensored && ModelCatalog.uncensoredAlternative(spec) == null
        }
        assertFalse(ModelCatalog.hasUncensoredAlternative(noSibling))
        // The UI still offers a real nearest alternative as a hint.
        assertNotNull(ModelCatalog.nearestUncensoredAlternative(noSibling))
    }
}