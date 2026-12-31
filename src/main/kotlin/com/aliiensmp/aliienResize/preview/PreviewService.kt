package com.aliiensmp.aliienResize.preview

import com.aliiensmp.aliienResize.AliienResize
import com.aliiensmp.aliienResize.config.Messages
import com.aliiensmp.aliienResize.config.Settings
import com.aliiensmp.core.utils.DebugUtils
import com.aliiensmp.core.utils.MessageUtils
import io.papermc.paper.threadedregions.scheduler.ScheduledTask
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.logging.Level
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.NamespacedKey
import org.bukkit.entity.Player
import org.bukkit.persistence.PersistentDataType

class PreviewService(
    private val plugin: AliienResize,
    private val ghostAdapter: PreviewGhostAdapter? = null,
) {
    private val playersInPreview = ConcurrentHashMap<UUID, PreviewSession>()

    private class LeashTask(val session: PreviewSession, val task: ScheduledTask)

    private val leashTasks = ConcurrentHashMap<UUID, LeashTask>()
    private val shuttingDown = AtomicBoolean()
    private val restoreKey = NamespacedKey(plugin, "preview_restore")

    companion object {
        private const val LEASH_CHECK_PERIOD_TICKS = 10L
    }

    // Mainly for tests
    fun getPlayerPreviewSession(playerUuid: UUID): PreviewSession? = playersInPreview[playerUuid]

    fun isInPreview(playerUuid: UUID): Boolean = playersInPreview.containsKey(playerUuid)

    fun Player.enterPreviewMode(previewScale: Double) {
        if (!Settings.PREVIEW_ENABLED) {
            DebugUtils.send(
                "Player ${this.name} tried to enter the preview mode, but this feature is disabled."
            )
            MessageUtils.send(this, Messages.PREFIX, Messages.PREVIEW_DISABLED)
            return
        }

        if (ghostAdapter == null) {
            DebugUtils.send(
                Level.WARNING,
                "Player ${this.name} tried to enter preview mode, but this feature is currently not available (check if you have PacketEvents on your server)",
            )
            MessageUtils.send(this, Messages.PREFIX, Messages.PREVIEW_FAIL)
            return
        }

        val world =
            Bukkit.getWorld(Settings.PREVIEW_SPAWN_WORLD)
                ?: run {
                    DebugUtils.send(
                        "Preview world '${Settings.PREVIEW_SPAWN_WORLD}' is not loaded; cannot preview for ${this.name}."
                    )
                    MessageUtils.send(this, Messages.PREFIX, Messages.PREVIEW_FAIL)
                    return
                }

        val player = this
        val playerUuid = player.uniqueId
        val previousLocation = player.location.clone()
        val previousGameMode = player.gameMode
        val previewSession =
            PreviewSession(
                playerUuid = playerUuid,
                previousLocation = previousLocation,
                previousGameMode = previousGameMode,
                previewScale = previewScale,
            )

        playersInPreview.putIfAbsent(playerUuid, previewSession)?.let {
            DebugUtils.send(
                "Player ${player.name} tried to enter the preview mode, but they were already in it."
            )
            MessageUtils.send(player, Messages.PREFIX, Messages.PREVIEW_ALREADY)
            return
        }

        player.saveRestoreData(previousLocation, previousGameMode)

        val spawnLocation =
            Location(
                world,
                Settings.PREVIEW_SPAWN_X,
                Settings.PREVIEW_SPAWN_Y,
                Settings.PREVIEW_SPAWN_Z,
                Settings.PREVIEW_SPAWN_YAW.toFloat(),
                Settings.PREVIEW_SPAWN_PITCH.toFloat(),
            )

        val ghostLocation =
            Location(
                world,
                Settings.PREVIEW_NPC_X,
                Settings.PREVIEW_NPC_Y,
                Settings.PREVIEW_NPC_Z,
                Settings.PREVIEW_NPC_YAW.toFloat(),
                Settings.PREVIEW_NPC_PITCH.toFloat(),
            )

        player.teleportAsync(spawnLocation).thenAccept { success ->
            if (!success) {
                discardEntry(previewSession)

                // Only clear PDC if no newer preview session replaced this one.
                if (playersInPreview[playerUuid] == null) {
                    player.scheduler.run(
                        plugin,
                        { _ ->
                            if (player.isOnline && playersInPreview[playerUuid] == null) {
                                player.clearRestoreData()
                            }
                        },
                        null,
                    )
                }
                DebugUtils.send(
                    "Teleport to preview room failed for ${player.name}; session rolled back."
                )
                return@thenAccept
            }

            player.scheduler.run(
                plugin,
                { _ ->
                    if (!player.isOnline) {
                        discardEntry(previewSession)
                        return@run
                    }

                    /*
                    If leavePreviewMode already removed the session while
                    teleportAsync was in flight, leave before mutating gamemode or
                    sending ghost packets to avoid a stale callback flash.
                    */
                    if (playersInPreview[playerUuid] !== previewSession) {
                        DebugUtils.send(
                            "Skipping ghost spawn for ${player.name}; preview session ended during teleport."
                        )
                        return@run
                    }

                    player.gameMode = GameMode.SPECTATOR
                    val ghostHandle = ghostAdapter.spawnGhost(player, ghostLocation, previewScale)
                    if (ghostHandle == null) {
                        if (discardEntry(previewSession)) {
                            player.restorePreviewLocation(previewSession, Messages.PREVIEW_FAIL)
                        }
                        return@run
                    }

                    /*
                    The identity check above is not a lock, so
                    leavePreviewMode could still have removed the entry between the check
                    and spawnGhost(). If the entry was removed or replaced, destroy the
                    just-spawned ghost immediately so its entity ID / tab profile never leak.
                    */
                    val spawnedSession = previewSession.copy(ghost = ghostHandle)
                    val currentSession =
                        playersInPreview.computeIfPresent(playerUuid) { _, current ->
                            if (current === previewSession) spawnedSession else current
                        }
                    if (currentSession !== spawnedSession) {
                        ghostAdapter.destroyGhost(player, ghostHandle)
                        DebugUtils.send(
                            "Destroyed orphaned preview ghost for ${player.name} after concurrent exit."
                        )
                        return@run
                    }

                    if (Settings.PREVIEW_MAX_DISTANCE > 0.0) {
                        startLeashTask(
                            player = player,
                            expectedSession = spawnedSession,
                            anchorLocation = ghostLocation,
                            maxDistanceSquared =
                                Settings.PREVIEW_MAX_DISTANCE * Settings.PREVIEW_MAX_DISTANCE,
                        )
                    }

                    MessageUtils.send(player, Messages.PREFIX, Messages.PREVIEW_SUCCESS)
                },
                null,
            )
        }
    }

    private fun startLeashTask(
        player: Player,
        expectedSession: PreviewSession,
        anchorLocation: Location,
        maxDistanceSquared: Double,
    ) {
        val playerUuid = player.uniqueId
        val anchorWorldId = anchorLocation.world?.uid ?: return

        val retired = AtomicBoolean()
        val task =
            player.scheduler.runAtFixedRate(
                plugin,
                { scheduledTask ->
                    if (!player.isOnline || playersInPreview[playerUuid] !== expectedSession) {
                        scheduledTask.cancel()
                        removeLeashTask(expectedSession)
                        return@runAtFixedRate
                    }

                    val currentLoc = player.location
                    val worldMismatch = currentLoc.world?.uid != anchorWorldId
                    val exceededRadius =
                        !worldMismatch &&
                            currentLoc.distanceSquared(anchorLocation) > maxDistanceSquared

                    if (worldMismatch || exceededRadius) {
                        scheduledTask.cancel()
                        removeLeashTask(expectedSession)
                        DebugUtils.send(
                            "Ejecting ${player.name} from preview mode (worldMismatch=$worldMismatch, exceededRadius=$exceededRadius)."
                        )
                        player.leavePreviewMode()
                    }
                },
                {
                    retired.set(true)
                    removeLeashTask(expectedSession)
                },
                LEASH_CHECK_PERIOD_TICKS,
                LEASH_CHECK_PERIOD_TICKS,
            )

        task ?: return
        val leash = LeashTask(expectedSession, task)
        var replaced: LeashTask? = null
        val registered =
            leashTasks.compute(playerUuid) { _, existing ->
                if (
                    retired.get() ||
                        shuttingDown.get() ||
                        playersInPreview[playerUuid] !== expectedSession
                ) {
                    existing
                } else {
                    replaced = existing
                    leash
                }
            }
        if (registered !== leash) task.cancel()
        replaced?.task?.cancel()
    }

    fun Player.leavePreviewMode(isLeaveEvent: Boolean = false) {
        val player = this
        val playerUuid = player.uniqueId

        val session =
            playersInPreview.remove(playerUuid)
                ?: run {
                    if (!isLeaveEvent) {
                        DebugUtils.send(
                            "Player ${player.name} just tried to leave the preview mode, but they were not in it to begin with."
                        )
                        MessageUtils.send(player, Messages.PREFIX, Messages.PREVIEW_NOT_IN)
                    }
                    return
                }

        removeLeashTask(session)?.cancel()
        DebugUtils.send("Removing player ${player.name} from the preview mode.")
        ghostAdapter?.destroyGhost(player, session.ghost)

        if (isLeaveEvent) {
            player.saveRestoreData(session.previousLocation, session.previousGameMode)
            DebugUtils.send("Player ${player.name} left while in preview mode.")
            return
        }

        player.restorePreviewLocation(session, Messages.PREVIEW_LEAVE)
    }

    private fun Player.restorePreviewLocation(session: PreviewSession, message: String) {
        val player = this
        player.clearRestoreData()

        player.teleportAsync(session.previousLocation).thenRun {
            player.scheduler.run(
                plugin,
                { _ ->
                    if (!player.isOnline) return@run
                    player.gameMode = session.previousGameMode
                    MessageUtils.send(player, Messages.PREFIX, message)
                },
                null,
            )

            Bukkit.getGlobalRegionScheduler()
                .run(
                    plugin,
                    { _ -> DebugUtils.send("Player ${player.name} has left the preview mode.") },
                )
        }
    }

    fun shutdown() {
        shuttingDown.set(true)
        (leashTasks.keys + playersInPreview.keys).forEach { playerUuid ->
            leashTasks.remove(playerUuid)?.task?.cancel()
        }
    }

    private fun removeLeashTask(session: PreviewSession): ScheduledTask? {
        var removed: ScheduledTask? = null
        leashTasks.computeIfPresent(session.playerUuid) { _, leash ->
            if (leash.session !== session) return@computeIfPresent leash
            removed = leash.task
            null
        }
        return removed
    }

    private fun discardEntry(session: PreviewSession): Boolean {
        var removed = false
        playersInPreview.computeIfPresent(session.playerUuid) { _, current ->
            if (current !== session) return@computeIfPresent current
            removed = true
            null
        }
        removeLeashTask(session)?.cancel()
        return removed
    }

    fun Player.clearRestoreData() {
        this.persistentDataContainer.remove(restoreKey)
    }

    fun Player.saveRestoreData(loc: Location, gameMode: GameMode) {
        val worldName = loc.world?.name ?: return
        val data =
            listOf(
                worldName,
                loc.x.toString(),
                loc.y.toString(),
                loc.z.toString(),
                loc.yaw.toString(),
                loc.pitch.toString(),
                gameMode.name,
            )
        this.persistentDataContainer.set(restoreKey, PersistentDataType.LIST.strings(), data)
    }

    fun Player.consumeRestoreData(): Pair<Location, GameMode>? {
        val pdc = this.persistentDataContainer
        val raw = pdc.get(restoreKey, PersistentDataType.LIST.strings()) ?: return null
        pdc.remove(restoreKey)

        if (raw.size != 7) {
            DebugUtils.send(
                Level.WARNING,
                "Malformed preview restore PDC data for ${this.name} (size=${raw.size}); cleared.",
            )
            return null
        }

        val world =
            Bukkit.getWorld(raw[0])
                ?: run {
                    DebugUtils.send(
                        Level.WARNING,
                        "World '${raw[0]}' is not loaded; cannot resend player ${this.name} to previous location.",
                    )
                    return null
                }
        val x = raw[1].toDoubleOrNull() ?: return null
        val y = raw[2].toDoubleOrNull() ?: return null
        val z = raw[3].toDoubleOrNull() ?: return null
        val yaw = raw[4].toFloatOrNull() ?: return null
        val pitch = raw[5].toFloatOrNull() ?: return null
        val gameMode = runCatching { GameMode.valueOf(raw[6]) }.getOrNull() ?: return null

        return Location(world, x, y, z, yaw, pitch) to gameMode
    }
}
