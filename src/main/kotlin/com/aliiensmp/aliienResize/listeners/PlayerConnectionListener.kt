package com.aliiensmp.aliienResize.listeners

import com.aliiensmp.aliienResize.AliienResize
import com.aliiensmp.core.utils.DebugUtils
import java.util.logging.Level
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerJoinEvent
import org.bukkit.event.player.PlayerQuitEvent

class PlayerConnectionListener(private val plugin: AliienResize) : Listener {

    @EventHandler
    fun onJoin(event: PlayerJoinEvent) {
        val player = event.player
        DebugUtils.send("PlayerJoinEvent fired for ${player.name}. Initiating data load.")
        plugin.playerDataService.loadPlayer(player)

        with(plugin.previewService) {
            player.consumeRestoreData()?.let { (restoreLocation, previousGameMode) ->
                player.scheduler.run(
                    plugin,
                    { _ ->
                        if (!player.isOnline) {
                            return@run
                        }

                        player.teleportAsync(restoreLocation).thenAccept { success ->
                            player.scheduler.run(
                                plugin,
                                { _ ->
                                    if (!player.isOnline) {
                                        return@run
                                    }
                                    player.gameMode = previousGameMode

                                    if (success) {
                                        DebugUtils.send(
                                            "Restored previous location for ${player.name}"
                                        )
                                    } else {
                                        DebugUtils.send(
                                            Level.WARNING,
                                            "Preview restore teleport failed for ${player.name}. Gamemode was still recovered though.",
                                        )
                                    }
                                },
                                null,
                            )
                        }
                    },
                    null,
                )
            }
        }
    }

    @EventHandler
    fun onQuit(event: PlayerQuitEvent) {
        DebugUtils.send("PlayerQuitEvent fired for ${event.player.name}. Initiating data save.")
        with(plugin.previewService) { event.player.leavePreviewMode(isLeaveEvent = true) }
        plugin.playerDataService.savePlayer(event.player.uniqueId)
    }
}
