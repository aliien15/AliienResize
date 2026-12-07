package com.aliiensmp.aliienResize

import com.aliiensmp.aliienResize.economy.currencyOptions.CustomEconomy
import com.aliiensmp.aliienResize.economy.currencyOptions.Vault
import com.aliiensmp.aliienResize.hooks.VaultExpansion
import net.milkbowl.vault.economy.Economy
import net.milkbowl.vault.economy.EconomyResponse
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`

class EconomyTest : PluginFixture() {
    @Test
    fun `experience rounds up and rejects overdrafts without changing balance`() {
        settings.set("hooks.experience.enabled", true)
        currencies.loadCurrencies()
        val xp = currencies.getCurrency("experience")!!
        assertTrue(xp.isValid)
        assertEquals("Experience", currencies.getSuffix("EXPERIENCE"))
        player.level = 3
        assertFalse(xp.withdraw(player, 3.01))
        assertTrue(xp.withdraw(player, -5.0))
        assertEquals(3, player.level)
        assertTrue(xp.withdraw(player, 2.1))
        assertEquals(0, player.level)
        settings.set("hooks.experience.enabled", false)
        currencies.loadCurrencies()
        assertNull(currencies.getCurrency("Experience"))
    }

    @Test
    fun `absent hooks refuse payment and Vault propagates transaction failures`() {
        val absent = VaultExpansion(plugin)
        `when`(plugin.vaultExpansion).thenReturn(absent)
        val vault = Vault(plugin, "$")
        val custom = CustomEconomy("gold", "%gold%", "take", "g")
        assertFalse(absent.hasPermissions)
        assertFalse(vault.withdraw(player, 1.0))
        assertFalse(custom.withdraw(player, 1.0))

        val hook = mock(VaultExpansion::class.java)
        val economy = mock(Economy::class.java)
        `when`(plugin.vaultExpansion).thenReturn(hook)
        `when`(hook.hasEconomy).thenReturn(true)
        `when`(hook.economy).thenReturn(economy)
        assertFalse(vault.withdraw(player, 2.0))
        verify(economy, never()).withdrawPlayer(player, 2.0)
        `when`(economy.has(player, 2.0)).thenReturn(true)
        val response = mock(EconomyResponse::class.java)
        `when`(economy.withdrawPlayer(player, 2.0)).thenReturn(response)
        `when`(response.transactionSuccess()).thenReturn(false, true)
        assertFalse(vault.withdraw(player, 2.0))
        assertTrue(vault.withdraw(player, 2.0))
    }
}
