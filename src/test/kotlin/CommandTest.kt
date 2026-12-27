package com.aliiensmp.aliienResize

import com.aliiensmp.aliienResize.commands.AdminCommands
import com.aliiensmp.aliienResize.commands.PlayerCommands
import com.aliiensmp.aliienResize.config.Settings
import com.aliiensmp.aliienResize.config.Sizes
import com.aliiensmp.aliienResize.data.PlayerDataService
import com.aliiensmp.aliienResize.database.options.None
import com.aliiensmp.aliienResize.listeners.PlayerConnectionListener
import com.aliiensmp.aliienResize.listeners.WorldListener
import com.aliiensmp.aliienResize.preview.PreviewService
import java.util.UUID
import java.util.concurrent.CompletableFuture
import net.kyori.adventure.text.Component
import org.bukkit.Location
import org.bukkit.World
import org.bukkit.attribute.Attribute
import org.bukkit.block.Block
import org.bukkit.entity.Player
import org.bukkit.event.player.PlayerChangedWorldEvent
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.util.BoundingBox
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotSame
import org.junit.jupiter.api.Test
import org.mockito.Mockito.anyInt
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.mock
import org.mockito.Mockito.spy
import org.mockito.Mockito.`when`

class CommandTest : PluginFixture() {
    @Test
    fun `commands and world changes enforce limits collision and blacklist`() {
        val target = mock(Player::class.java)
        val world = mock(World::class.java)
        val block = mock(Block::class.java)
        val scheduler = immediateScheduler()
        val service = PlayerDataService(plugin)
        val persistentData = mock(PersistentDataContainer::class.java)
        val id = UUID.randomUUID()
        `when`(target.uniqueId).thenReturn(id)
        `when`(target.name).thenReturn("Test")
        `when`(target.world).thenReturn(world)
        `when`(world.name).thenReturn("Arena")
        `when`(target.location).thenReturn(Location(world, 0.5, 0.0, 0.5))
        `when`(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenReturn(block)
        `when`(block.boundingBox).thenReturn(BoundingBox(0.0, 2.0, 0.0, 1.0, 3.0, 1.0))
        `when`(target.scheduler).thenReturn(scheduler)
        `when`(target.persistentDataContainer).thenReturn(persistentData)
        `when`(plugin.playerDataService).thenReturn(service)
        `when`(plugin.name).thenReturn("AliienResize")
        val previewService = PreviewService(plugin)
        `when`(plugin.previewService).thenReturn(previewService)
        `when`(plugin.databaseProvider).thenReturn(None())
        `when`(plugin.databaseReady).thenReturn(CompletableFuture.completedFuture(true))
        val connections = PlayerConnectionListener(plugin)
        val commands = PlayerCommands(plugin)
        val admin = AdminCommands(plugin)
        val data = service.getPlayerData(id)
        val sounds = Settings.SOUNDS_ENABLED
        Settings.SOUNDS_ENABLED = false
        try {
            data.scale = 0.25
            connections.onJoin(PlayerJoinEvent(target, Component.empty()))
            assertEquals(1.0, data.scale)
            commands.onScale(target, Settings.SCALE_MIN - 1)
            commands.onScale(target, 1.5)
            admin.onScale(target, target, 1.5, null)
            assertEquals(1.0, data.scale)
            admin.onScale(target, target, 1.5, "-F")
            assertEquals(1.5, data.scale)
            commands.clearSize(target)
            assertEquals(1.0, data.scale)
            `when`(block.isPassable).thenReturn(true)
            commands.onScale(target, 1.5)
            assertEquals(1.5, data.scale)
            Settings.BLACKLISTED_WORLDS.add("arena")
            commands.clearSize(target)
            assertEquals(1.5, data.scale)
            WorldListener(plugin).onPlayerChangeWorld(PlayerChangedWorldEvent(target, world))
            assertEquals(1.0, data.scale)
            `when`(target.hasPermission("aliien.resize.bypass.worldblacklist")).thenReturn(true)
            commands.onScale(target, 1.5)
            WorldListener(plugin).onPlayerChangeWorld(PlayerChangedWorldEvent(target, world))
            assertEquals(1.5, data.scale)
            connections.onQuit(
                PlayerQuitEvent(target, Component.empty(), PlayerQuitEvent.QuitReason.DISCONNECTED)
            )
            assertNotSame(data, service.getPlayerData(id))
        } finally {
            Settings.BLACKLISTED_WORLDS.remove("arena")
            Settings.SOUNDS_ENABLED = sounds
        }
    }

    @Test
    fun `named sizes require permission and admin commands can force set and clear`() {
        loadSizes()
        val sprite = Sizes.SIZES_BY_ID.getValue("sprite")
        val target = spy(player)
        doReturn(immediateScheduler()).`when`(target).scheduler
        doReturn(null).`when`(target).getAttribute(Attribute.GENERIC_SCALE)
        val service = PlayerDataService(plugin)
        `when`(plugin.playerDataService).thenReturn(service)
        val data = service.getPlayerData(target.uniqueId)
        val commands = PlayerCommands(plugin)
        commands.resize(target, sprite)
        assertEquals(1.0, data.scale)
        doReturn(true).`when`(target).hasPermission(sprite.permission)
        commands.resize(target, sprite)
        assertEquals(sprite.scale, data.scale)
        val admin = AdminCommands(plugin)
        admin.clearSize(target, target, "-f")
        assertEquals(1.0, data.scale)
        admin.resizePlayer(target, target, sprite, "-f")
        assertEquals(sprite.scale, data.scale)
    }
}
