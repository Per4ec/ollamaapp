package io.zephyr.local.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HardwareFitTest {

    private fun phone(ramGb: Int, soc: String = "Snapdragon 8 Gen 2") = HardwareProfile(
        manufacturer = "Test",
        model = "Phone",
        soc = soc,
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
    fun fourGigabytePhoneRejectsSevenB() {
        val hw = phone(4)
        assertTrue(PerformanceModel.fit(ModelCatalog.byId("qwen25-1.5b"), hw).fits)
        assertFalse(PerformanceModel.fit(ModelCatalog.byId("qwen25-7b"), hw).fits)
    }

    @Test
    fun eightGigabytePhoneRejectsSevenBUsesThreeB() {
        val hw = phone(8)
        assertTrue(PerformanceModel.fit(ModelCatalog.byId("qwen25-3b"), hw).fits)
        assertFalse(PerformanceModel.fit(ModelCatalog.byId("qwen25-7b"), hw).fits)
    }

    @Test
    fun twelveGigabytePhoneFitsSevenBWithReasonableContext() {
        val hw = phone(12)
        val fit = PerformanceModel.fit(ModelCatalog.byId("qwen25-7b"), hw)
        assertTrue(fit.fits)
        assertTrue(fit.maxContext >= 8192)
        assertTrue(fit.maxContext <= 32768)
    }

    @Test
    fun contextNeverExceedsTrainingWindow() {
        val hw = phone(16)
        val fit = PerformanceModel.fit(ModelCatalog.byId("gemma2-9b"), hw)
        assertTrue(fit.maxContext <= 8192)
    }

    @Test
    fun selectionAlwaysHasThreeModels() {
        listOf(4, 8, 12, 16).forEach { ram ->
            val (speed, brain, coding) = PerformanceModel.heuristicSelection(phone(ram))
            assertTrue(speed.size == 3 && brain.size == 3 && coding.size == 3)
        }
    }
}
