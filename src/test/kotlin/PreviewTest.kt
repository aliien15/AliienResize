package com.aliiensmp.aliienResize

import be.seeseemelk.mockbukkit.MockBukkit
import com.aliiensmp.aliienResize.config.Messages
import com.aliiensmp.aliienResize.config.Settings
import com.aliiensmp.aliienResize.listeners.TeleportationListener
import com.aliiensmp.aliienResize.preview.GhostHandle
import com.aliiensmp.aliienResize.preview.PreviewGhostAdapter
import com.aliiensmp.aliienResize.preview.PreviewService
import com.aliiensmp.core.config.ConfigManager
import com.aliiensmp.core.utils.MessageUtils
import io.papermc.paper.threadedregions.scheduler.ScheduledTask
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.function.Consumer
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.event.player.PlayerTeleportEvent
import org.bukkit.event.player.PlayerTeleportEvent.TeleportCause
import org.bukkit.persistence.PersistentDataContainer
import org.bukkit.persistence.PersistentDataType
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.any
import org.mockito.Mockito.clearInvocations
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.eq
import org.mockito.Mockito.inOrder
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockStatic
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.verifyNoMoreInteractions
import org.mockito.Mockito.`when`

class PreviewTest : PluginFixture() {
    private val ghostAdapter = mock(PreviewGhostAdapter::class.java)
    private lateinit var service: PreviewService
    private val restoreData = mock(PersistentDataContainer::class.java)
    private val ghost = GhostHandle(-100_000, UUID.randomUUID())
    private lateinit var ghostLocation: Location
    private val viewer = mock(Player::class.java)
    private val playerId = UUID.randomUUID()
    private lateinit var originalLocation: Location
    private lateinit var previewLocation: Location
    private val entryTeleport = CompletableFuture<Boolean>()

    @BeforeEach
    fun configurePreview() {
        `when`(plugin.name).thenReturn("AliienResize")
        service = PreviewService(plugin, ghostAdapter)
        `when`(viewer.persistentDataContainer).thenReturn(restoreData)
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

    private class Leash(
        val task: ScheduledTask,
        val check: Consumer<ScheduledTask>,
        val retire: Runnable,
    )

    private fun captureLeashes(): List<Leash> {
        val scheduled = mutableListOf<Leash>()
        val scheduler = viewer.scheduler
        `when`(scheduler.runAtFixedRate(eq(plugin), any(), any(), eq(10L), eq(10L))).thenAnswer {
            invocation ->
            val task = mock(ScheduledTask::class.java)
            scheduled.add(Leash(task, invocation.getArgument(1), invocation.getArgument(2)))
            task
        }
        return scheduled
    }

    @AfterEach
    fun cleanUpLeashes() {
        service.shutdown()
        ConfigManager.bindConfig(config("settings"), Settings)
    }

    @Test
    fun `listener blocks only spectate teleports while the player is in preview`() {
        `when`(plugin.previewService).thenReturn(service)
        val listener = TeleportationListener(plugin)
        val beforePreview =
            PlayerTeleportEvent(viewer, originalLocation, previewLocation, TeleportCause.SPECTATE)

        listener.onTeleportation(beforePreview)
        assertFalse(beforePreview.isCancelled)

        with(service) { viewer.enterPreviewMode(1.75) }
        entryTeleport.complete(true)
        val spectate =
            PlayerTeleportEvent(viewer, previewLocation, originalLocation, TeleportCause.SPECTATE)
        val pluginTeleport =
            PlayerTeleportEvent(viewer, previewLocation, originalLocation, TeleportCause.PLUGIN)

        listener.onTeleportation(spectate)
        listener.onTeleportation(pluginTeleport)
        assertTrue(spectate.isCancelled)
        assertFalse(pluginTeleport.isCancelled)

        with(service) { viewer.leavePreviewMode(isLeaveEvent = true) }
        val afterPreview =
            PlayerTeleportEvent(viewer, previewLocation, originalLocation, TeleportCause.SPECTATE)
        listener.onTeleportation(afterPreview)
        assertFalse(afterPreview.isCancelled)
    }

    @Test
    fun `failed ghost spawn ends preview and requests return teleport`() {
        val scheduled = captureLeashes()
        `when`(ghostAdapter.spawnGhost(viewer, ghostLocation, 1.75)).thenReturn(null)
        `when`(viewer.teleportAsync(originalLocation)).thenReturn(CompletableFuture<Boolean>())

        with(service) { viewer.enterPreviewMode(1.75) }
        entryTeleport.complete(true)

        assertNull(service.getPlayerPreviewSession(playerId))
        assertTrue(scheduled.isEmpty())
        verify(viewer).teleportAsync(originalLocation)
    }

    @Test
    fun `leash measures from the NPC and exits beyond the configured radius`() {
        Settings.PREVIEW_MAX_DISTANCE = 2.0
        val scheduled = captureLeashes()
        `when`(viewer.teleportAsync(originalLocation)).thenReturn(CompletableFuture<Boolean>())

        with(service) { viewer.enterPreviewMode(1.75) }
        entryTeleport.complete(true)
        val leash = scheduled.single()
        `when`(viewer.location).thenReturn(ghostLocation.clone().add(-2.0, 0.0, 0.0))
        leash.check.accept(leash.task)
        assertSame(ghost, service.getPlayerPreviewSession(playerId)?.ghost)
        verify(leash.task, never()).cancel()

        `when`(viewer.location).thenReturn(ghostLocation.clone().add(-2.25, 0.0, 0.0))
        leash.check.accept(leash.task)

        assertNull(service.getPlayerPreviewSession(playerId))
        verify(leash.task).cancel()
        verify(ghostAdapter).destroyGhost(viewer, ghost)
        verify(viewer).teleportAsync(originalLocation)
    }

    @Test
    fun `leash exits preview after a world change`() {
        val scheduled = captureLeashes()
        `when`(viewer.teleportAsync(originalLocation)).thenReturn(CompletableFuture<Boolean>())
        with(service) { viewer.enterPreviewMode(1.75) }
        entryTeleport.complete(true)

        val leash = scheduled.single()
        leash.check.accept(leash.task)

        assertNull(service.getPlayerPreviewSession(playerId))
        verify(leash.task).cancel()
        verify(viewer).teleportAsync(originalLocation)
    }

    @Test
    fun `disabled radius does not schedule a leash`() {
        Settings.PREVIEW_MAX_DISTANCE = -1.0
        val scheduled = captureLeashes()

        with(service) { viewer.enterPreviewMode(1.75) }
        entryTeleport.complete(true)

        assertEquals(0, scheduled.size)
        assertSame(ghost, service.getPlayerPreviewSession(playerId)?.ghost)
    }

    @Test
    fun `late failure and retired callback leave the replacement leash active`() {
        val scheduled = captureLeashes()
        with(service) { viewer.enterPreviewMode(1.75) }
        with(service) { viewer.leavePreviewMode(isLeaveEvent = true) }

        val secondTeleport = CompletableFuture<Boolean>()
        `when`(viewer.teleportAsync(previewLocation)).thenReturn(secondTeleport)
        with(service) { viewer.enterPreviewMode(1.75) }
        secondTeleport.complete(true)
        val oldLeash = scheduled.single()
        with(service) { viewer.leavePreviewMode(isLeaveEvent = true) }
        verify(oldLeash.task).cancel()

        val currentTeleport = CompletableFuture<Boolean>()
        `when`(viewer.teleportAsync(previewLocation)).thenReturn(currentTeleport)
        with(service) { viewer.enterPreviewMode(1.75) }
        currentTeleport.complete(true)
        val replacement = service.getPlayerPreviewSession(playerId)
        val currentLeash = scheduled.last()

        entryTeleport.complete(false)
        oldLeash.retire.run()

        assertSame(replacement, service.getPlayerPreviewSession(playerId))
        verify(currentLeash.task, never()).cancel()
        service.shutdown()
        service.shutdown()
        verify(currentLeash.task).cancel()
    }

    @Test
    fun `disconnect cleanup destroys the ghost and saves restore data`() {
        with(service) { viewer.enterPreviewMode(1.75) }
        entryTeleport.complete(true)
        verify(viewer).gameMode = GameMode.SPECTATOR
        assertSame(ghost, service.getPlayerPreviewSession(playerId)?.ghost)
        clearInvocations(viewer, restoreData)

        with(service) { viewer.leavePreviewMode(isLeaveEvent = true) }

        assertNull(service.getPlayerPreviewSession(playerId))
        val calls = inOrder(ghostAdapter, restoreData)
        calls.verify(ghostAdapter).destroyGhost(viewer, ghost)
        calls
            .verify(restoreData)
            .set(
                eq(NamespacedKey(plugin, "preview_restore")),
                any<PersistentDataType<List<String>, List<String>>>(),
                eq(listOf("home", "12.5", "65.0", "-4.5", "22.0", "9.0", "ADVENTURE")),
            )
        verify(viewer, never()).teleportAsync(originalLocation)
        verify(viewer, never()).scheduler
        clearInvocations(viewer)

        with(service) { viewer.leavePreviewMode(isLeaveEvent = true) }

        verify(viewer).uniqueId
        verifyNoMoreInteractions(viewer)
    }

    @Test
    fun `entry callback cannot spawn after the session is removed even while the viewer is online`() {
        with(service) { viewer.enterPreviewMode(1.75) }
        with(service) { viewer.leavePreviewMode(isLeaveEvent = true) }

        entryTeleport.complete(true)

        assertNull(service.getPlayerPreviewSession(playerId))
        verify(viewer, never()).gameMode = GameMode.SPECTATOR
        verify(ghostAdapter).destroyGhost(viewer, null)
        verifyNoMoreInteractions(ghostAdapter)
    }

    @Test
    fun `offline viewer is discarded when entry finishes before quit cleanup runs`() {
        with(service) { viewer.enterPreviewMode(1.75) }
        `when`(viewer.isOnline).thenReturn(false)

        entryTeleport.complete(true)

        assertNull(service.getPlayerPreviewSession(playerId))
        verify(viewer, never()).gameMode = GameMode.SPECTATOR
        verifyNoInteractions(ghostAdapter)
    }

    @Test
    fun `disconnect during spawn destroys the orphaned ghost`() {
        doAnswer {
                with(service) { viewer.leavePreviewMode(isLeaveEvent = true) }
                ghost
            }
            .`when`(ghostAdapter)
            .spawnGhost(viewer, ghostLocation, 1.75)
        with(service) { viewer.enterPreviewMode(1.75) }

        entryTeleport.complete(true)

        assertNull(service.getPlayerPreviewSession(playerId))
        val calls = inOrder(viewer, ghostAdapter)
        calls.verify(viewer).gameMode = GameMode.SPECTATOR
        calls.verify(ghostAdapter).spawnGhost(viewer, ghostLocation, 1.75)
        calls.verify(ghostAdapter).destroyGhost(viewer, null)
        calls.verify(ghostAdapter).destroyGhost(viewer, ghost)
    }

    @Test
    fun `late success or failure cannot affect a replacement session`() {
        for (success in listOf(true, false)) {
            val oldTeleport = CompletableFuture<Boolean>()
            `when`(viewer.teleportAsync(previewLocation)).thenReturn(oldTeleport)
            with(service) { viewer.enterPreviewMode(1.75) }
            with(service) { viewer.leavePreviewMode(isLeaveEvent = true) }
            `when`(viewer.teleportAsync(previewLocation)).thenReturn(CompletableFuture<Boolean>())
            with(service) { viewer.enterPreviewMode(0.75) }
            val replacement = requireNotNull(service.getPlayerPreviewSession(playerId))

            oldTeleport.complete(success)

            assertSame(replacement, service.getPlayerPreviewSession(playerId))
            verify(viewer, never()).gameMode = GameMode.SPECTATOR
            with(service) { viewer.leavePreviewMode(isLeaveEvent = true) }
        }
    }

    @Test
    fun `duplicate entry preserves original session and failed teleport clears it`() {
        with(service) { viewer.enterPreviewMode(1.75) }
        val session = requireNotNull(service.getPlayerPreviewSession(playerId))
        assertEquals(playerId, session.playerUuid)
        assertEquals(originalLocation, session.previousLocation)
        assertEquals(GameMode.ADVENTURE, session.previousGameMode)
        assertEquals(1.75, session.previewScale)

        with(service) { viewer.enterPreviewMode(0.75) }

        assertSame(session, service.getPlayerPreviewSession(playerId))
        verify(viewer).teleportAsync(previewLocation)
        entryTeleport.complete(false)
        assertNull(service.getPlayerPreviewSession(playerId))
        verify(viewer, never()).gameMode = GameMode.SPECTATOR
    }

    @Test
    fun `disabled preview reports disabled even without PacketEvents`() {
        Settings.PREVIEW_ENABLED = false
        val unavailableService = PreviewService(plugin)

        mockStatic(MessageUtils::class.java).use { messages ->
            with(unavailableService) { viewer.enterPreviewMode(1.75) }

            messages.verify {
                MessageUtils.send(viewer, Messages.PREFIX, Messages.PREVIEW_DISABLED)
            }
            messages.verifyNoMoreInteractions()
        }
    }

    @Test
    fun `disabled preview leaves the player untouched`() {
        settings.set("preview.enabled", false)
        ConfigManager.bindConfig(settings, Settings)
        with(service) { viewer.enterPreviewMode(1.75) }

        assertNull(service.getPlayerPreviewSession(playerId))
        verify(viewer, never()).teleportAsync(any(Location::class.java))
        verify(viewer, never()).gameMode = GameMode.SPECTATOR
    }
}
