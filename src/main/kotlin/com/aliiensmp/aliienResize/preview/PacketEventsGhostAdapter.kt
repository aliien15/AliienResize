package com.aliiensmp.aliienResize.preview

import com.aliiensmp.core.utils.DebugUtils
import com.github.retrooper.packetevents.PacketEvents
import com.github.retrooper.packetevents.protocol.attribute.Attributes
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes
import com.github.retrooper.packetevents.protocol.player.GameMode
import com.github.retrooper.packetevents.protocol.player.TextureProperty
import com.github.retrooper.packetevents.protocol.player.UserProfile
import com.github.retrooper.packetevents.util.Vector3d
import com.github.retrooper.packetevents.wrapper.PacketWrapper
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoRemove
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoUpdate
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateAttributes
import java.util.EnumSet
import java.util.Optional
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import org.bukkit.Location
import org.bukkit.entity.Player

class PacketEventsGhostAdapter
internal constructor(private val packetSender: (Player) -> ((PacketWrapper<*>) -> Unit)?) :
    PreviewGhostAdapter {
    constructor() :
        this({ viewer ->
            PacketEvents.getAPI().playerManager.getUser(viewer)?.let { user ->
                { packet -> user.sendPacket(packet) }
            }
        })

    // Negative IDs avoid colliding with server-allocated entity IDs
    private val nextEntityId = AtomicInteger(-100_000)

    override fun spawnGhost(viewer: Player, location: Location, scale: Double): GhostHandle? {
        val send = packetSender(viewer)
        val ghostId = nextEntityId.getAndDecrement()
        val ghostUuid = UUID.randomUUID()

        val textures =
            viewer.playerProfile.properties
                .filter { it.name == "textures" }
                .map { TextureProperty(it.name, it.value, it.signature) }

        val profile = UserProfile(ghostUuid, viewer.name, textures)

        send?.let {
            val infoAdd =
                WrapperPlayServerPlayerInfoUpdate(
                    EnumSet.of(
                        WrapperPlayServerPlayerInfoUpdate.Action.ADD_PLAYER,
                        WrapperPlayServerPlayerInfoUpdate.Action.UPDATE_LISTED,
                    ),
                    WrapperPlayServerPlayerInfoUpdate.PlayerInfo(
                        profile,
                        false, // unlisted in tab
                        0,
                        GameMode.SURVIVAL,
                        null,
                        null,
                    ),
                )
            send(infoAdd)

            val spawn =
                WrapperPlayServerSpawnEntity(
                    ghostId,
                    Optional.of(ghostUuid),
                    EntityTypes.PLAYER,
                    Vector3d(location.x, location.y, location.z),
                    location.pitch,
                    location.yaw,
                    location.yaw,
                    0,
                    Optional.empty(),
                )
            send(spawn)

            // TODO: change this
            val metadata = WrapperPlayServerEntityMetadata(ghostId, emptyList())
            send(metadata)
        }

        val handle = GhostHandle(ghostId, ghostUuid)
        updateScale(viewer, handle, scale)
        DebugUtils.send("Spawned preview ghost (id=$ghostId, scale=$scale) for ${viewer.name}")
        return handle
    }

    override fun updateScale(viewer: Player, ghost: GhostHandle, scale: Double) {
        val send = packetSender(viewer) ?: return
        val attributeType =
            resolveScaleAttribute()
                ?: run {
                    DebugUtils.send(
                        "Scale attribute type not found in PacketEvents registry for ${viewer.name}"
                    )
                    return
                }

        val prop = WrapperPlayServerUpdateAttributes.Property(attributeType, scale, emptyList())
        send(WrapperPlayServerUpdateAttributes(ghost.entityId, listOf(prop)))
    }

    override fun destroyGhost(viewer: Player, ghost: GhostHandle?) {
        ghost ?: return
        packetSender(viewer)?.let { send ->
            send(WrapperPlayServerDestroyEntities(ghost.entityId))
            send(WrapperPlayServerPlayerInfoRemove(listOf(ghost.profileUuid)))

            DebugUtils.send("Destroyed preview ghost (id=${ghost.entityId}) for ${viewer.name}.")
        }
    }

    private fun resolveScaleAttribute() =
        Attributes.getByName("minecraft:generic.scale") ?: Attributes.getByName("minecraft:scale")
}
