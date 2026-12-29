package com.aliiensmp.aliienResize.listeners

import com.aliiensmp.aliienResize.AliienResize
import org.bukkit.event.EventHandler
import org.bukkit.event.Listener
import org.bukkit.event.player.PlayerTeleportEvent

class TeleportationListener(private val plugin: AliienResize) : Listener {

    @EventHandler
    fun onTeleportation(event: PlayerTeleportEvent) {
        if (event.cause != PlayerTeleportEvent.TeleportCause.SPECTATE) {
            return
        }

        if (!plugin.previewService.isInPreview(event.player.uniqueId)) {
            return
        }

        event.isCancelled = true
    }
}
