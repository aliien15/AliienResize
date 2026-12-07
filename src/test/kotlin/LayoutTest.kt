package com.aliiensmp.aliienResize

import com.aliiensmp.aliienResize.config.Sizes
import com.aliiensmp.aliienResize.converters.MenuLayoutConverter
import com.aliiensmp.aliienResize.menus.main.SizeFilter
import com.aliiensmp.core.lib.boostedyaml.YamlDocument
import java.io.File
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class LayoutTest {
    @TempDir lateinit var directory: File

    @Test
    fun `migration persists only unique in-range slots and protects custom layouts`() {
        val file = File(directory, "menu.yml")
        val menu = YamlDocument.create(file)
        val sizes = YamlDocument.create(File(directory, "sizes.yml"))
        val converter = MenuLayoutConverter(menu, sizes)
        val path = MenuLayoutConverter.SIZE_SLOTS_PATH
        menu.set("menu-settings.rows", 3)
        assertFalse(converter.needsConverting())
        sizes.set("sizes.invalid.gui.slot", 27)
        assertFalse(converter.convert().join())
        listOf(26, -1, 0, 26).forEachIndexed { index, slot ->
            sizes.set("sizes.item$index.gui.slot", slot)
        }
        menu.set(path, listOf(8))
        assertFalse(converter.convert().join())
        menu.set(path, listOf(20, 21, 22, 23, 24))
        val original = Sizes.SIZES_SLOTS
        try {
            assertTrue(converter.convert().join())
            assertEquals(listOf(0, 26), Sizes.SIZES_SLOTS)
            assertEquals(listOf(0, 26), YamlDocument.create(file).getIntList(path))
            assertFalse(converter.needsConverting())
        } finally {
            Sizes.SIZES_SLOTS = original
        }
    }

    @Test
    fun `filters cycle and accept mixed case with a safe fallback`() {
        var current = SizeFilter.ALL
        for (filter in SizeFilter.entries) {
            assertEquals(filter, current)
            assertEquals(filter, SizeFilter.fromString(filter.displayName))
            current = current.getNext()
        }
        assertEquals(SizeFilter.ALL, current)
        assertEquals(SizeFilter.ALL, SizeFilter.fromString("?"))
    }
}
