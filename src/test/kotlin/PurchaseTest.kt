package com.aliiensmp.aliienResize

import com.aliiensmp.aliienResize.config.Confirmation
import com.aliiensmp.aliienResize.config.Sizes
import com.aliiensmp.aliienResize.data.PlayerDataService
import com.aliiensmp.aliienResize.economy.CurrencyManager
import com.aliiensmp.aliienResize.economy.CurrencyProvider
import com.aliiensmp.aliienResize.hooks.VaultExpansion
import com.aliiensmp.aliienResize.menus.main.ResizeMenu
import com.aliiensmp.aliienResize.utils.FileUtils
import com.aliiensmp.core.config.ConfigManager
import net.milkbowl.vault.permission.Permission
import org.bukkit.attribute.Attribute
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.mockito.Mockito.spy
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`

class PurchaseTest : PluginFixture() {
    private val buyer by lazy { spy(player) }
    private val service = PlayerDataService(plugin)
    private val vault = mock(VaultExpansion::class.java)
    private val log = mock(FileUtils::class.java)
    private val sprite
        get() = Sizes.SIZES_BY_ID.getValue("sprite")

    private val data
        get() = service.getPlayerData(buyer.uniqueId)

    @BeforeEach
    fun configurePurchase() {
        doReturn(immediateScheduler()).`when`(buyer).scheduler
        doReturn(null).`when`(buyer).getAttribute(Attribute.GENERIC_SCALE)
        `when`(plugin.playerDataService).thenReturn(service)
        `when`(plugin.vaultExpansion).thenReturn(vault)
        `when`(vault.hasPermissions).thenReturn(true)
        `when`(plugin.fileUtils).thenReturn(log)
        settings.set("hooks.experience.enabled", true)
        currencies.loadCurrencies()
        val sizes = exampleSizes()
        sizes.set("sizes.sprite.price.enabled", true)
        sizes.set("sizes.sprite.price.currency", "EXPERIENCE")
        sizes.set("sizes.sprite.price.amount", 2.5)
        val menu = config("main-menu")
        ConfigManager.bindConfig(menu, Sizes)
        Sizes.loadFromConfigs(sizes, menu, plugin)
        Confirmation.loadFromConfig(config("confirmation-menu"), plugin)
        buyer.level = 5
    }

    private fun purchase(action: String) {
        val slot = Sizes.SIZES_SLOTS[Sizes.SIZE_MENU_ITEMS.indexOfFirst { it.id == sprite.id }]
        ResizeMenu(plugin).openMenu(buyer, 1)
        click(buyer, slot)
        click(
            buyer,
            Confirmation.CONFIRMATION_MENU_ITEMS.first { it.action.name == action }.slots.first(),
        )
    }

    private fun assertUnchanged(level: Int = 5) {
        assertEquals(level, buyer.level)
        assertEquals(1.0, data.scale)
        verifyNoInteractions(log)
    }

    @Test
    fun `insufficient funds leave purchase untouched`() {
        buyer.level = 2
        purchase("CONFIRM")
        assertUnchanged(2)
    }

    @Test
    fun `cancelling leaves purchase untouched`() {
        purchase("CANCEL")
        assertUnchanged()
    }

    @Test
    fun `missing permissions provider prevents payment`() {
        `when`(vault.hasPermissions).thenReturn(false)
        purchase("CONFIRM")
        assertUnchanged()
    }

    @Test
    fun `disabled currency prevents payment`() {
        settings.set("hooks.experience.enabled", false)
        currencies.loadCurrencies()
        purchase("CONFIRM")
        assertUnchanged()
    }

    @Test
    fun `confirmation charges once and grants permission`() {
        val permissions = mock(Permission::class.java)
        `when`(vault.permissions).thenReturn(permissions)
        purchase("CONFIRM")
        assertEquals(2, buyer.level)
        assertEquals(sprite.scale, data.scale)
        verify(log).logPurchase(buyer, sprite, sprite.price)
        verify(permissions).playerAdd(null, buyer, sprite.permission)
    }

    @Test
    fun `rejected withdrawal grants no permission and leaves scale unchanged`() {
        val manager = mock(CurrencyManager::class.java)
        val currency = mock(CurrencyProvider::class.java)
        val permissions = mock(Permission::class.java)
        `when`(vault.permissions).thenReturn(permissions)
        `when`(plugin.currencyManager).thenReturn(manager)
        `when`(manager.getCurrency(sprite.price.currency)).thenReturn(currency)
        `when`(manager.getSuffix(sprite.price.currency)).thenReturn("XP")
        `when`(currency.isValid).thenReturn(true)
        `when`(currency.hasBalance(buyer, sprite.price.price)).thenReturn(true)
        `when`(currency.withdraw(buyer, sprite.price.price)).thenReturn(false)

        purchase("CONFIRM")

        verify(currency).withdraw(buyer, sprite.price.price)
        verifyNoInteractions(permissions)
        assertUnchanged()
    }
}
