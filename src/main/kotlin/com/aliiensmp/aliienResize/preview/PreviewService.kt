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

class PreviewService(private val plugin: AliienResize) {
    private val playersInPreview = ConcurrentHashMap<UUID, PreviewSession>()

    fun getPlayerPreviewSession(playerUuid: UUID): PreviewSession? {
        return playersInPreview[playerUuid]
    }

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

        player.teleportAsync(spawnLocation).thenAccept { success ->
            if (!success) {
                playersInPreview.remove(playerUuid)
                DebugUtils.send(
                    "Teleport to preview room failed for ${player.name}; session rolled back."
                )
                return@thenAccept
            }

            player.scheduler.run(
                plugin,
                { _ ->
                    if (!player.isOnline) return@run
                    player.gameMode = GameMode.SPECTATOR
                    MessageUtils.send(player, Messages.PREFIX, Messages.PREVIEW_SUCCESS)
                    // TODO: spawn the scaled packet NPC using previewSession.previewScale
                },
                null,
            )
        }
    }

    fun leavePreviewMode(player: Player, isLeaveEvent: Boolean = false) {
        val playerUuid = player.uniqueId
        val session = playersInPreview.remove(playerUuid)
        if (session == null) {
            if (!isLeaveEvent) {
                DebugUtils.send(
                    "Player ${player.name} just tried to leave the preview mode, but they were not in it to begin with."
                )
                MessageUtils.send(player, Messages.PREFIX, Messages.PREVIEW_NOT_IN)
            }
            return
        }

        DebugUtils.send("Removing player ${player.name} from the preview mode.")

        // TODO: destroy the packet NPC here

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
