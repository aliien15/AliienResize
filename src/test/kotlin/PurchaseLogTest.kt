package com.aliiensmp.aliienResize

import com.aliiensmp.aliienResize.config.Settings
import com.aliiensmp.aliienResize.config.Sizes
import com.aliiensmp.aliienResize.config.data.PriceData
import com.aliiensmp.aliienResize.utils.FileUtils
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PurchaseLogTest : PluginFixture() {
    @Test
    fun `purchases flush in order on shutdown`() {
        loadSizes()
        val sprite = Sizes.SIZES_BY_ID.getValue("sprite")
        val log = FileUtils(plugin)
        try {
            log.logPurchase(null, sprite, null)
            for (price in listOf(4.0, 2.5)) log.logPurchase(
                player,
                sprite,
                PriceData(true, "XP", price),
            )
        } finally {
            log.shutdown()
        }
        val lines = File(directory, Settings.LOGGING_FILE).readLines()
        assertEquals(2, lines.size)
        assertTrue(lines.first().contains("'sprite' for 4 XP"))
        assertTrue(lines.last().contains("2.5 XP"))
    }

    @Test
    fun `disabled logging creates no file`() {
        loadSizes()
        val sprite = Sizes.SIZES_BY_ID.getValue("sprite")
        val enabled = Settings.LOGGING_ENABLED
        val log = FileUtils(plugin)
        try {
            Settings.LOGGING_ENABLED = false
            log.logPurchase(player, sprite, sprite.price)
        } finally {
            log.shutdown()
            Settings.LOGGING_ENABLED = enabled
        }
        assertFalse(File(directory, Settings.LOGGING_FILE).exists())
    }
}
