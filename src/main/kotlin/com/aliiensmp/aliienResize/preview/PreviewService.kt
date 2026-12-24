package com.aliiensmp.aliienResize.preview

import com.aliiensmp.aliienResize.AliienResize
import com.aliiensmp.aliienResize.config.Messages
import com.aliiensmp.aliienResize.config.Settings
import com.aliiensmp.core.utils.DebugUtils
import com.aliiensmp.core.utils.MessageUtils
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import org.bukkit.Bukkit
import org.bukkit.GameMode
import org.bukkit.Location
import org.bukkit.entity.Player

class PreviewService(
    private val plugin: AliienResize,
    private val ghostAdapter: PreviewGhostAdapter = PacketEventsGhostAdapter(),
) {
    private val playersInPreview = ConcurrentHashMap<UUID, PreviewSession>()

    // Mainly for tests
    fun getPlayerPreviewSession(playerUuid: UUID): PreviewSession? = playersInPreview[playerUuid]

    fun enterPreviewMode(player: Player, previewScale: Double) {
        if (!Settings.PREVIEW_ENABLED) {
            DebugUtils.send(
                "Player ${player.name} tried to enter the preview mode, but this feature is disabled."
            )
            MessageUtils.send(player, Messages.PREFIX, Messages.PREVIEW_DISABLED)
            return
        }

        val world = Bukkit.getWorld(Settings.PREVIEW_SPAWN_WORLD)
        if (world == null) {
            DebugUtils.send(
                "Preview world '${Settings.PREVIEW_SPAWN_WORLD}' is not loaded; cannot preview for ${player.name}."
            )
            MessageUtils.send(player, Messages.PREFIX, Messages.PREVIEW_FAIL)
            return
        }

        val playerUuid = player.uniqueId
        val previewSession =
            PreviewSession(
                playerUuid = playerUuid,
                previousLocation = player.location.clone(),
                previousGameMode = player.gameMode,
                previewScale = previewScale,
            )

        playersInPreview.putIfAbsent(playerUuid, previewSession)?.let {
            DebugUtils.send(
                "Player ${player.name} tried to enter the preview mode, but they were already in it."
            )
            MessageUtils.send(player, Messages.PREFIX, Messages.PREVIEW_ALREADY)
            return
        }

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

                    MessageUtils.send(player, Messages.PREFIX, Messages.PREVIEW_SUCCESS)
                },
                null,
            )
        }
    }

    private fun discardEntry(session: PreviewSession) {
        playersInPreview.computeIfPresent(session.playerUuid) { _, current ->
            if (current === session) null else current
        }
    }

    fun leavePreviewMode(player: Player, isLeaveEvent: Boolean = false) {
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

        DebugUtils.send("Removing player ${player.name} from the preview mode.")
        ghostAdapter.destroyGhost(player, session.ghost)

        if (isLeaveEvent) {
            // During PlayerQuitEvent, restore immediately so they don't relog in Spectator mode
            player.gameMode = session.previousGameMode
            player.teleportAsync(session.previousLocation)
            DebugUtils.send("Player ${player.name} left while in preview mode; state restored.")
            return
        }

        player.teleportAsync(session.previousLocation).thenRun {
            player.scheduler.run(
                plugin,
                { _ ->
                    if (!player.isOnline) return@run
                    player.gameMode = session.previousGameMode
                    MessageUtils.send(player, Messages.PREFIX, Messages.PREVIEW_LEAVE)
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
}
