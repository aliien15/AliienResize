package com.aliiensmp.aliienResize

import com.aliiensmp.aliienResize.config.Confirmation
import com.aliiensmp.aliienResize.config.Sizes
import com.aliiensmp.aliienResize.data.PlayerDataService
import com.aliiensmp.aliienResize.menus.confirmation.ConfirmationMenu
import com.aliiensmp.aliienResize.menus.main.ResizeMenu
import com.aliiensmp.aliienResize.menus.main.SizeFilter
import com.aliiensmp.core.config.ConfigManager
import com.aliiensmp.core.menu.MenuHolder
import org.bukkit.Material
import org.bukkit.inventory.ItemStack
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.spy
import org.mockito.Mockito.`when`
import probe.verifySizes

class MenuTest : PluginFixture() {
    @Test
    fun `bundled menus reload without duplicates`() {
        val menu = config("main-menu")
        ConfigManager.bindConfig(menu, Sizes)
        val confirmation = config("confirmation-menu")
        ConfigManager.bindConfig(confirmation, Confirmation)
        val sizes = config("sizes")
        repeat(2) {
            Sizes.loadFromConfigs(sizes, menu, plugin)
            Confirmation.loadFromConfig(confirmation, plugin)
            assertEquals(Sizes.SIZES_BY_ID.size, Sizes.SIZE_MENU_ITEMS.size)
            assertTrue(Confirmation.CONFIRMATION_MENU_ITEMS.isNotEmpty())
        }
        verifySizes(directory.resolve("sizes.yml"))
        val size = Sizes.SIZES_BY_ID.values.first()
        `when`(plugin.playerDataService).thenReturn(PlayerDataService(plugin))
        val resize = ResizeMenu(plugin)
        for (filter in SizeFilter.entries) {
            resize.openMenu(player, -1, filter)
            val inventory = player.openInventory.topInventory
            assertEquals(Sizes.MENU_ROWS * 9, inventory.size)
            val expected =
                Sizes.SIZES_BY_ID.values.count {
                    when (filter) {
                        SizeFilter.ALL -> true
                        SizeFilter.SMALL -> it.scale < 1
                        SizeFilter.BIG -> it.scale > 1
                        SizeFilter.OWNED -> player.hasPermission(it.permission)
                        SizeFilter.LOCKED -> !player.hasPermission(it.permission)
                        SizeFilter.PURCHASABLE -> it.price.isPurchasable
                    }
                }
            assertEquals(
                minOf(expected, Sizes.SIZES_SLOTS.size),
                Sizes.SIZES_SLOTS.count { inventory.getItem(it) != null },
                filter.name,
            )
        }
        val item = ItemStack(Material.DIAMOND)
        ConfirmationMenu(plugin).openMenu(player, size, item, {}, {})
        assertEquals(
            item.type,
            player.openInventory.topInventory
                .getItem(Confirmation.CONFIRMATION_MENU_DISPLAY_SLOTS.first())
                ?.type,
        )
    }

    @Test
    fun `page requests are clamped to the first and last available pages`() {
        val slots = Sizes.SIZES_SLOTS
        try {
            Sizes.SIZES_SLOTS = listOf(slots.first())
            loadSizes()
            assertTrue(Sizes.MENU_MAX_PAGE > 1)
            `when`(plugin.playerDataService).thenReturn(PlayerDataService(plugin))
            for ((request, expected) in listOf(-10 to 1, 999 to Sizes.MENU_MAX_PAGE)) {
                ResizeMenu(plugin).openMenu(player, request)
                val holder = player.openInventory.topInventory.holder as MenuHolder
                assertEquals(expected, holder.page)
                assertTrue(holder.inventory.getItem(slots.first()) != null)
            }
        } finally {
            Sizes.SIZES_SLOTS = slots
        }
    }

    @Test
    fun `next and previous buttons navigate between pages`() {
        val viewer = spy(player)
        doReturn(immediateScheduler()).`when`(viewer).scheduler
        `when`(plugin.playerDataService).thenReturn(PlayerDataService(plugin))
        val slots = Sizes.SIZES_SLOTS
        try {
            Sizes.SIZES_SLOTS = listOf(slots.first())
            loadSizes()
            ResizeMenu(plugin).openMenu(viewer, 1)
            fun navigate(page: Int, action: String, expected: Int) {
                val button =
                    Sizes.ACTION_ITEMS_BY_PAGE.getValue(page).first { it.action.name == action }
                click(viewer, button.slot)
                val holder = viewer.openInventory.topInventory.holder as MenuHolder
                assertEquals(expected, holder.page)
            }
            navigate(1, "NEXT_PAGE", 2)
            navigate(2, "PREVIOUS_PAGE", 1)
        } finally {
            Sizes.SIZES_SLOTS = slots
        }
    }
}
