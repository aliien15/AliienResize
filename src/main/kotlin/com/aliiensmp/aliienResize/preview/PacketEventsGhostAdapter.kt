package com.aliiensmp.aliienResize.preview

import com.aliiensmp.core.utils.DebugUtils
import com.github.retrooper.packetevents.PacketEvents
import com.github.retrooper.packetevents.protocol.attribute.Attributes
import com.github.retrooper.packetevents.protocol.entity.data.EntityData
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes
import com.github.retrooper.packetevents.protocol.player.ClientVersion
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
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerTeams
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerTeams.CollisionRule
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerTeams.NameTagVisibility
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerTeams.OptionData
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerTeams.ScoreBoardTeamInfo
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerTeams.TeamMode
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateAttributes
import java.util.EnumSet
import java.util.Optional
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.logging.Level
import net.kyori.adventure.text.Component
import net.kyori.adventure.text.format.NamedTextColor
import org.bukkit.Location
import org.bukkit.entity.Player

class PacketEventsGhostAdapter
internal constructor(
    private val packetSender: (Player) -> ((PacketWrapper<*>) -> Unit)?,
    private val versionResolver: (Player) -> ClientVersion? = {
        // Bukkit sends native server packets before any protocol translation.
        PacketEvents.getAPI().serverManager.version.toClientVersion()
    },
) : PreviewGhostAdapter {
    constructor() :
        this({ viewer ->
            PacketEvents.getAPI().playerManager.getUser(viewer)?.let { user ->
                { packet -> user.sendPacket(packet) }
            }
        })

    companion object {
        internal fun isApiReady(): Boolean =
            runCatching {
                    val api = PacketEvents.getAPI() ?: return@runCatching false
                    api.isLoaded && api.isInitialized
                }
                .getOrElse { ex ->
                    DebugUtils.send(
                        Level.WARNING,
                        "PacketEvents API readiness check failed: ${ex.message}",
                    )
                    false
                }
    }

    // Negative IDs avoid colliding with server-allocated entity IDs
    private val nextEntityId = AtomicInteger(-100_000)

    override fun spawnGhost(viewer: Player, location: Location, scale: Double): GhostHandle? {
        val send =
            packetSender(viewer)
                ?: run {
                    DebugUtils.send(
                        Level.WARNING,
                        "Cannot spawn preview ghost for ${viewer.name}: no packet sender.",
                    )
                    return null
                }
        val ghostId = nextEntityId.getAndDecrement()
        val ghostUuid = UUID.randomUUID()
        val handle = GhostHandle(ghostId, ghostUuid)
        val profileName = teamNameFor(handle)

        val textures =
            viewer.playerProfile.properties
                .filter { it.name == "textures" }
                .map { TextureProperty(it.name, it.value, it.signature) }

        val profile = UserProfile(ghostUuid, profileName, textures)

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

        val protocolVersion = versionResolver(viewer)
        val skinMetadata = SkinLayersMetadataIndex.buildMetadata(protocolVersion)
        if (skinMetadata.isNotEmpty()) {
            send(WrapperPlayServerEntityMetadata(ghostId, skinMetadata))
        } else {
            DebugUtils.send(
                Level.FINE,
                "Skipping skin-layers EntityData for ${viewer.name} (version=${protocolVersion?.releaseName ?: "unknown"}).",
            )
        }

        val teamInfo =
            ScoreBoardTeamInfo(
                Component.empty(),
                Component.empty(),
                Component.empty(),
                NameTagVisibility.NEVER,
                CollisionRule.NEVER,
                NamedTextColor.WHITE,
                OptionData.NONE,
            )
        send(
            WrapperPlayServerTeams(
                teamNameFor(handle),
                TeamMode.CREATE,
                teamInfo,
                listOf(profileName),
            )
        )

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
            send(
                WrapperPlayServerTeams(
                    teamNameFor(ghost),
                    TeamMode.REMOVE,
                    null as ScoreBoardTeamInfo?,
                    emptyList(),
                )
            )
            DebugUtils.send("Destroyed preview ghost (id=${ghost.entityId}) for ${viewer.name}.")
        }
    }

    private fun teamNameFor(ghost: GhostHandle): String =
        "ar_" + ghost.profileUuid.toString().replace("-", "").take(13)

    private fun resolveScaleAttribute() =
        Attributes.getByName("minecraft:generic.scale") ?: Attributes.getByName("minecraft:scale")

    internal object SkinLayersMetadataIndex {
        private const val SKIN_PARTS_MASK: Byte = 0x7F

        fun resolve(version: ClientVersion?): Int? {
            version ?: return null
            return when {
                version.isNewerThanOrEquals(ClientVersion.V_1_21) &&
                    version.isOlderThan(ClientVersion.V_1_21_9) -> 17
                // The skin-parts byte moved to Avatar in 1.21.9.
                version.isNewerThanOrEquals(ClientVersion.V_1_21_9) &&
                    version.isOlderThanOrEquals(ClientVersion.V_26_3) -> 16
                else -> null
            }
        }

        fun buildMetadata(version: ClientVersion?): List<EntityData<*>> =
            resolve(version)
                ?.let { index -> listOf(EntityData(index, EntityDataTypes.BYTE, SKIN_PARTS_MASK)) }
                .orEmpty()
    }
}
