package com.aliiensmp.aliienResize.preview

import java.util.UUID
import org.bukkit.GameMode
import org.bukkit.Location

data class PreviewSession(
    val playerUuid: UUID,
    val previousLocation: Location,
    val previousGameMode: GameMode,
    val previewScale: Double,
    val ghost: GhostHandle? = null,
)
