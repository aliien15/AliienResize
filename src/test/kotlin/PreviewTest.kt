package com.aliiensmp.aliienResize

import be.seeseemelk.mockbukkit.MockBukkit
import com.aliiensmp.aliienResize.config.Settings
import com.aliiensmp.aliienResize.preview.GhostHandle
import com.aliiensmp.aliienResize.preview.PreviewGhostAdapter
import com.aliiensmp.aliienResize.preview.PreviewService
import com.aliiensmp.core.config.ConfigManager
import java.util.UUID
import java.util.concurrent.CompletableFuture
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.entity.Player
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.any
import org.mockito.Mockito.clearInvocations
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.verifyNoMoreInteractions
import org.mockito.Mockito.`when`

class PreviewTest : PluginFixture() {
    private val ghostAdapter = mock(PreviewGhostAdapter::class.java)
    private val service = PreviewService(plugin, ghostAdapter)
    private val ghost = GhostHandle(-100_000, UUID.randomUUID())
    private lateinit var ghostLocation: Location
    private val viewer = mock(Player::class.java)
    private val playerId = UUID.randomUUID()
    private lateinit var originalLocation: Location
    private lateinit var previewLocation: Location
    private val entryTeleport = CompletableFuture<Boolean>()

    @BeforeEach
    fun configurePreview() {
        val server = MockBukkit.getMock()!!
        originalLocation = Location(server.addSimpleWorld("home"), 12.5, 65.0, -4.5, 22f, 9f)
        previewLocation = Location(server.addSimpleWorld("preview"), -10.5, 72.0, 30.5, 90f, -15f)
        settings.set("preview.enabled", true)
        settings.set("preview.spawn.world", "preview")
        settings.set("preview.spawn.x", previewLocation.x)
        settings.set("preview.spawn.y", previewLocation.y)
        settings.set("preview.spawn.z", previewLocation.z)
        settings.set("preview.spawn.yaw", previewLocation.yaw.toDouble())
        settings.set("preview.spawn.pitch", previewLocation.pitch.toDouble())
        ghostLocation = Location(previewLocation.world, -13.5, 73.0, 27.5, -45f, 20f)
        settings.set("preview.npc.x", ghostLocation.x)
        settings.set("preview.npc.y", ghostLocation.y)
        settings.set("preview.npc.z", ghostLocation.z)
        settings.set("preview.npc.yaw", ghostLocation.yaw.toDouble())
        settings.set("preview.npc.pitch", ghostLocation.pitch.toDouble())
        ConfigManager.bindConfig(settings, Settings)
        `when`(ghostAdapter.spawnGhost(viewer, ghostLocation, 1.75)).thenReturn(ghost)

        `when`(viewer.uniqueId).thenReturn(playerId)
        `when`(viewer.name).thenReturn("PreviewViewer")
        `when`(viewer.location).thenReturn(originalLocation)
        `when`(viewer.gameMode).thenReturn(GameMode.ADVENTURE)
        `when`(viewer.isOnline).thenReturn(true)
        val scheduler = immediateScheduler()
        `when`(viewer.scheduler).thenReturn(scheduler)
        `when`(viewer.teleportAsync(previewLocation)).thenReturn(entryTeleport)
    }

    @Test
    fun `disconnect cleanup restores game mode before requesting the return teleport`() {
        service.enterPreviewMode(viewer, 1.75)
        entryTeleport.complete(true)
        verify(viewer).gameMode = GameMode.SPECTATOR
        assertSame(ghost, service.getPlayerPreviewSession(playerId)?.ghost)
        val returnTeleport = CompletableFuture<Boolean>()
        `when`(viewer.teleportAsync(originalLocation)).thenReturn(returnTeleport)
        clearInvocations(viewer)

        service.leavePreviewMode(viewer, isLeaveEvent = true)

        assertNull(service.getPlayerPreviewSession(playerId))
        val calls = inOrder(ghostAdapter, viewer)
        calls.verify(ghostAdapter).destroyGhost(viewer, ghost)
        calls.verify(viewer).gameMode = GameMode.ADVENTURE
        calls.verify(viewer).teleportAsync(originalLocation)
        assertFalse(returnTeleport.isDone)
        verify(viewer, never()).scheduler
        clearInvocations(viewer)

        service.leavePreviewMode(viewer, isLeaveEvent = true)

        verify(viewer).uniqueId
        verifyNoMoreInteractions(viewer)
    }

    @Test
    fun `entry callback cannot spawn after the session is removed even while the viewer is online`() {
        service.enterPreviewMode(viewer, 1.75)
        `when`(viewer.teleportAsync(originalLocation))
            .thenReturn(CompletableFuture.completedFuture(true))
        service.leavePreviewMode(viewer, isLeaveEvent = true)

        entryTeleport.complete(true)

        assertNull(service.getPlayerPreviewSession(playerId))
        verify(viewer).gameMode = GameMode.ADVENTURE
        verify(viewer).teleportAsync(originalLocation)
        verify(viewer, never()).gameMode = GameMode.SPECTATOR
        verify(ghostAdapter).destroyGhost(viewer, null)
        verifyNoMoreInteractions(ghostAdapter)
    }

    @Test
    fun `offline viewer is discarded when entry finishes before quit cleanup runs`() {
        service.enterPreviewMode(viewer, 1.75)
        `when`(viewer.isOnline).thenReturn(false)

        entryTeleport.complete(true)

        assertNull(service.getPlayerPreviewSession(playerId))
        verify(viewer, never()).gameMode = GameMode.SPECTATOR
        verifyNoInteractions(ghostAdapter)
    }

    @Test
    fun `disconnect during spawn destroys the orphaned ghost`() {
        `when`(viewer.teleportAsync(originalLocation))
            .thenReturn(CompletableFuture.completedFuture(true))
        doAnswer {
                service.leavePreviewMode(viewer, isLeaveEvent = true)
                ghost
            }
            .`when`(ghostAdapter)
            .spawnGhost(viewer, ghostLocation, 1.75)
        service.enterPreviewMode(viewer, 1.75)

        entryTeleport.complete(true)

        assertNull(service.getPlayerPreviewSession(playerId))
        val calls = inOrder(viewer, ghostAdapter)
        calls.verify(viewer).gameMode = GameMode.SPECTATOR
        calls.verify(ghostAdapter).spawnGhost(viewer, ghostLocation, 1.75)
        calls.verify(ghostAdapter).destroyGhost(viewer, null)
        calls.verify(viewer).gameMode = GameMode.ADVENTURE
        calls.verify(viewer).teleportAsync(originalLocation)
        calls.verify(ghostAdapter).destroyGhost(viewer, ghost)
    }

    @Test
    fun `late success or failure cannot affect a replacement session`() {
        for (success in listOf(true, false)) {
            val oldTeleport = CompletableFuture<Boolean>()
            `when`(viewer.teleportAsync(previewLocation)).thenReturn(oldTeleport)
            `when`(viewer.teleportAsync(originalLocation))
                .thenReturn(CompletableFuture.completedFuture(true))
            service.enterPreviewMode(viewer, 1.75)
            service.leavePreviewMode(viewer, isLeaveEvent = true)
            `when`(viewer.teleportAsync(previewLocation)).thenReturn(CompletableFuture<Boolean>())
            service.enterPreviewMode(viewer, 0.75)
            val replacement = requireNotNull(service.getPlayerPreviewSession(playerId))

            oldTeleport.complete(success)

            assertSame(replacement, service.getPlayerPreviewSession(playerId))
            verify(viewer, never()).gameMode = GameMode.SPECTATOR
            service.leavePreviewMode(viewer, isLeaveEvent = true)
        }
    }

    @Test
    fun `duplicate entry preserves original session and failed teleport clears it`() {
        service.enterPreviewMode(viewer, 1.75)
        val session = requireNotNull(service.getPlayerPreviewSession(playerId))
        assertEquals(playerId, session.playerUuid)
        assertEquals(originalLocation, session.previousLocation)
        assertEquals(GameMode.ADVENTURE, session.previousGameMode)
        assertEquals(1.75, session.previewScale)

        service.enterPreviewMode(viewer, 0.75)

        assertSame(session, service.getPlayerPreviewSession(playerId))
        verify(viewer).teleportAsync(previewLocation)
        entryTeleport.complete(false)
        assertNull(service.getPlayerPreviewSession(playerId))
        verify(viewer, never()).gameMode = GameMode.SPECTATOR
    }

    @Test
    fun `disabled preview leaves the player untouched`() {
        settings.set("preview.enabled", false)
        ConfigManager.bindConfig(settings, Settings)
        service.enterPreviewMode(viewer, 1.75)

        assertNull(service.getPlayerPreviewSession(playerId))
        verify(viewer, never()).teleportAsync(any(Location::class.java))
        verify(viewer, never()).gameMode = GameMode.SPECTATOR
    }
}
