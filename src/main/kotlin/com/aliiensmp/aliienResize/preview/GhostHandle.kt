package com.aliiensmp.aliienResize.preview

import java.util.UUID
import org.bukkit.Location
import org.bukkit.entity.Player

data class GhostHandle(val entityId: Int, val profileUuid: UUID)

interface PreviewGhostAdapter {
    fun spawnGhost(viewer: Player, location: Location, scale: Double): GhostHandle?

    fun updateScale(viewer: Player, ghost: GhostHandle, scale: Double)

    fun destroyGhost(viewer: Player, ghost: GhostHandle?)
}
