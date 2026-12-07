package com.aliiensmp.aliienResize

import com.aliiensmp.aliienResize.config.Sizes
import com.aliiensmp.aliienResize.data.PlayerDataService
import com.aliiensmp.aliienResize.hooks.PapiExpansion
import com.aliiensmp.aliienResize.utils.ResizeUtils
import java.util.UUID
import org.bukkit.attribute.Attribute
import org.bukkit.attribute.AttributeInstance
import org.bukkit.entity.Player
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.mockito.Mockito.anyDouble
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

class PlaceholderTest : PluginFixture() {
    @Test
    fun `placeholders reflect scale and reset callbacks`() {
        // MockBukkit 1.21 does not implement GENERIC_SCALE.
        val player = mock(Player::class.java)
        val attribute = mock(AttributeInstance::class.java)
        `when`(player.player).thenReturn(player)
        `when`(player.getAttribute(Attribute.GENERIC_SCALE)).thenReturn(attribute)
        var scale = 1.0
        `when`(attribute.value).thenAnswer { scale }
        doAnswer {
                scale = it.getArgument(0)
                null
            }
            .`when`(attribute)
            .baseValue = anyDouble()
        val data = PlayerDataService(plugin).getPlayerData(UUID.randomUUID())
        val papi = PapiExpansion(plugin)
        assertEquals("", papi.onRequest(null, "id"))
        assertNull(papi.onRequest(player, "missing"))
        assertTrue(ResizeUtils.hasEnoughSpace(player, 0.5))
        var calls = 0
        data.applyScaleOnEntityThread(player, 0.5) { calls++ }
        assertEquals("0.5x", papi.onRequest(player, "SCALE_FORMATTED"))
        assertEquals("Unknown", papi.onRequest(player, "name"))
        data.resetScaleOnEntityThread(player) { calls++ }
        assertEquals(2, calls)
        assertEquals("1.0", papi.onRequest(player, "scale"))
        assertEquals("Normal", papi.onRequest(player, "id"))
    }

    @Test
    fun `configured scale resolves to size id and display name`() {
        loadSizes()
        val target = mock(Player::class.java)
        val attribute = mock(AttributeInstance::class.java)
        val sprite = Sizes.SIZES_BY_ID.getValue("sprite")
        `when`(target.player).thenReturn(target)
        `when`(target.getAttribute(Attribute.GENERIC_SCALE)).thenReturn(attribute)
        `when`(attribute.value).thenReturn(sprite.scale)
        val papi = PapiExpansion(plugin)
        assertEquals("sprite", papi.onRequest(target, "ID"))
        assertEquals(sprite.gui.name, papi.onRequest(target, "NaMe"))
    }
}
