package probe

import com.aliiensmp.aliienResize.data.PlayerData
import com.aliiensmp.aliienResize.preview.PacketEventsGhostAdapter
import com.github.retrooper.packetevents.PacketEvents
import com.github.retrooper.packetevents.netty.buffer.ByteBufHelper
import com.github.retrooper.packetevents.netty.buffer.UnpooledByteBufAllocationHelper
import com.github.retrooper.packetevents.protocol.attribute.Attributes
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes
import com.github.retrooper.packetevents.protocol.packettype.PacketType
import com.github.retrooper.packetevents.protocol.player.ClientVersion
import com.github.retrooper.packetevents.wrapper.PacketWrapper
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoRemove
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoUpdate
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerTeams
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerTeams.TeamMode
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateAttributes
import java.lang.reflect.Proxy
import java.util.UUID
import org.bukkit.Bukkit
import org.bukkit.Location
import org.bukkit.attribute.Attribute
import org.bukkit.attribute.AttributeInstance
import org.bukkit.entity.Player
import org.bukkit.entity.Zombie

internal fun verifyResizeAndPackets(location: Location, expectedScale: Double) {
    val world = checkNotNull(location.world)
    val entity = world.spawn(location, Zombie::class.java)
    try {
        val scale = checkNotNull(entity.getAttribute(Attribute.GENERIC_SCALE))
        val id = UUID.randomUUID()
        val viewer = probeViewer(id, scale)
        val data = PlayerData(id)
        data.applyScaleOnEntityThread(viewer, expectedScale)
        check(data.scale == expectedScale && scale.value == expectedScale) {
            "Resize did not apply scale $expectedScale to the server attribute"
        }
        data.resetScaleOnEntityThread(viewer)
        check(data.scale == 1.0 && scale.value == 1.0) { "Resize did not reset scale to 1.0" }

        verifyGhostPackets(viewer, location, expectedScale)
    } finally {
        entity.remove()
    }
}

// Use a server-backed attribute and profile without needing a client login.
private fun probeViewer(id: UUID, scale: AttributeInstance): Player {
    val profile = Bukkit.createProfile(id, "ResizeProbe")
    return Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) {
        _,
        method,
        args ->
        when (method.name) {
            "getName" -> "ResizeProbe"
            "getUniqueId" -> id
            "getPlayerProfile" -> profile
            "getAttribute" -> {
                check(args?.single() == Attribute.GENERIC_SCALE)
                scale
            }
            else -> error("Unexpected probe viewer method: ${method.name}")
        }
    } as Player
}

private fun verifyGhostPackets(viewer: Player, location: Location, expectedScale: Double) {
    val packets = mutableListOf<PacketWrapper<*>>()
    val send: (PacketWrapper<*>) -> Unit = { packet ->
        roundTrip(packet)
        packets.add(packet)
    }
    val version = PacketEvents.getAPI().serverManager.version.toClientVersion()
    val adapter =
        PacketEventsGhostAdapter(
            packetSender = { recipient ->
                check(recipient === viewer)
                send
            }
        )
    val ghost = checkNotNull(adapter.spawnGhost(viewer, location, expectedScale))
    adapter.updateScale(viewer, ghost, 1.0)
    adapter.destroyGhost(viewer, ghost)

    check(packets.size == 9) {
        "Expected nine preview packets, got ${packets.map { it.javaClass.simpleName }}"
    }
    val info = packets[0] as WrapperPlayServerPlayerInfoUpdate
    val profile = info.entries.single()
    check(
        info.actions ==
            setOf(
                WrapperPlayServerPlayerInfoUpdate.Action.ADD_PLAYER,
                WrapperPlayServerPlayerInfoUpdate.Action.UPDATE_LISTED,
            )
    )
    check(profile.profileId == ghost.profileUuid && !profile.isListed)
    val spawn = packets[1] as WrapperPlayServerSpawnEntity
    check(spawn.entityId == ghost.entityId && spawn.uuid.orElseThrow() == ghost.profileUuid)
    check(spawn.entityType == EntityTypes.PLAYER)
    check(
        spawn.position.x == location.x &&
            spawn.position.y == location.y &&
            spawn.position.z == location.z
    )
    val metadata = packets[2] as WrapperPlayServerEntityMetadata
    check(metadata.entityId == ghost.entityId)
    val skinLayers = metadata.entityMetadata.single()
    val expectedIndex = if (version.isOlderThan(ClientVersion.V_1_21_9)) 17 else 16
    check(skinLayers.index == expectedIndex && skinLayers.type == EntityDataTypes.BYTE)
    check(skinLayers.value == 0x7F.toByte())
    val createTeam = packets[3] as WrapperPlayServerTeams
    check(createTeam.teamMode == TeamMode.CREATE && createTeam.teamInfo.isPresent)
    check(createTeam.players.single() == profile.gameProfile.name)
    check(createTeam.players.single() != viewer.name)
    for ((index, expected) in listOf(4 to expectedScale, 5 to 1.0)) {
        val update = packets[index] as WrapperPlayServerUpdateAttributes
        val property = update.properties.single()
        check(update.entityId == ghost.entityId && property.value == expected)
        check(property.attribute == Attributes.SCALE) {
            "Scale attribute did not survive the wire codec"
        }
    }
    check((packets[6] as WrapperPlayServerDestroyEntities).entityIds.single() == ghost.entityId)
    check(
        (packets[7] as WrapperPlayServerPlayerInfoRemove).profileIds.single() == ghost.profileUuid
    )
    val removeTeam = packets[8] as WrapperPlayServerTeams
    check(removeTeam.teamMode == TeamMode.REMOVE && removeTeam.teamName == createTeam.teamName)
    check(removeTeam.players.isEmpty() && removeTeam.teamInfo.isEmpty)
}

private fun roundTrip(packet: PacketWrapper<*>) {
    val version = PacketEvents.getAPI().serverManager.version.toClientVersion()
    val buffer = UnpooledByteBufAllocationHelper.buffer()
    try {
        packet.buffer = buffer
        packet.clientVersion = version
        val packetId = packet.nativePacketId
        check(
            packetId >= 0 &&
                PacketType.Play.Server.getById(version, packetId)?.wrapperClass == packet.javaClass
        ) {
            "Invalid packet ID $packetId for ${packet.javaClass.simpleName} on $version"
        }
        packet.write()
        packet.read()
        check(ByteBufHelper.readableBytes(buffer) == 0) {
            "Unread data after decoding ${packet.javaClass.simpleName} on $version"
        }
    } finally {
        packet.buffer = null
        ByteBufHelper.release(buffer)
    }
}
