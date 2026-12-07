package com.aliiensmp.aliienResize

import com.aliiensmp.aliienResize.config.Settings
import com.aliiensmp.aliienResize.config.Sizes
import com.aliiensmp.core.lib.boostedyaml.YamlDocument
import java.io.File
import org.bukkit.Material
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import probe.verifySizes

class SettingsTest : PluginFixture() {
    @Test
    fun `dynamic settings replace stale entries and support unlimited scales`() {
        settings.set("scale.min", -1.0)
        settings.set("scale.max", -1.0)
        settings.set("blacklisted-worlds", listOf("arena"))
        settings.set("hooks.custom-economy.currencies.Crystals.suffix", "gems")
        Settings.loadDynamicData(settings)
        assertEquals(0.0, Settings.SCALE_MIN)
        assertEquals(Double.MAX_VALUE, Settings.SCALE_MAX)
        assertEquals(setOf("arena"), Settings.BLACKLISTED_WORLDS)
        assertTrue("crystals" in Settings.CUSTOM_CURRENCIES)
        assertEquals("gems", currencies.getSuffix("custom_Crystals"))
        assertEquals("", currencies.getSuffix(null))
        assertNull(currencies.getCurrency(" "))
        for (prefix in listOf("ecobits", "ultraeconomy", "excellenteconomy", "rediseconomy")) {
            assertEquals("Gold", currencies.getSuffix("${prefix}_Gold"))
        }
        Settings.loadDynamicData(YamlDocument.create(File(directory, "empty.yml")))
        assertTrue(Settings.CUSTOM_CURRENCIES.isEmpty())
        assertTrue(Settings.BLACKLISTED_WORLDS.isEmpty())
        assertEquals(0.5, Settings.SCALE_MIN)
        assertEquals(2.0, Settings.SCALE_MAX)
    }

    @Test
    fun `invalid material falls back to stone without dropping size`() {
        val sizes = exampleSizes()
        sizes.set("sizes.sprite.gui.material", "NO_SUCH_MATERIAL")
        loadSizes(sizes)
        assertEquals(
            Material.STONE,
            Sizes.SIZE_MENU_ITEMS.single { it.id == "sprite" }.availableItem.type,
        )
    }

    @Test
    fun `probe accepts custom names and scales and detects stale values`() {
        val sizes = exampleSizes()
        sizes.save()
        loadSizes(sizes)
        val file = File(directory, "example-sizes.yml")
        assertEquals(0.73, verifySizes(file))
        assertEquals(1.83, Sizes.SIZES_BY_ID.getValue("titan").scale)

        sizes.set("sizes.Titan.scale", 1.27)
        sizes.save()
        assertThrows(IllegalStateException::class.java) { verifySizes(file) }
        loadSizes(sizes)
        assertEquals(0.73, verifySizes(file))
    }
}
