package com.aliiensmp.aliienResize

import com.aliiensmp.aliienResize.preview.PacketEventsGhostAdapter
import com.aliiensmp.aliienResize.preview.PacketEventsGhostAdapter.SkinLayersMetadataIndex
import com.destroystokyo.paper.profile.PlayerProfile
import com.github.retrooper.packetevents.PacketEvents
import com.github.retrooper.packetevents.PacketEventsAPI
import com.github.retrooper.packetevents.manager.server.ServerManager
import com.github.retrooper.packetevents.manager.server.ServerVersion
import com.github.retrooper.packetevents.protocol.entity.data.EntityData
import com.github.retrooper.packetevents.protocol.entity.data.EntityDataTypes
import com.github.retrooper.packetevents.protocol.player.ClientVersion
import com.github.retrooper.packetevents.settings.PacketEventsSettings
import com.github.retrooper.packetevents.wrapper.PacketWrapper
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerDestroyEntities
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerEntityMetadata
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoRemove
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfoUpdate
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSpawnEntity
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerTeams
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerTeams.TeamMode
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerUpdateAttributes
import org.bukkit.Location
import org.bukkit.entity.Player
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

class PacketEventsGhostAdapterTest {
    private var previousApi: PacketEventsAPI<*>? = null

    @BeforeEach
    fun installPacketEventsApi() {
        previousApi = PacketEvents.getAPI()
        val api = mock(PacketEventsAPI::class.java)
        val serverManager = mock(ServerManager::class.java)
        `when`(api.settings).thenReturn(PacketEventsSettings())
        `when`(api.serverManager).thenReturn(serverManager)
        `when`(serverManager.version).thenReturn(ServerVersion.V_1_21_6)
        PacketEvents.setAPI(api)
    }

    @AfterEach
    fun restorePacketEventsApi() {
        PacketEvents.setAPI(previousApi)
    }

    @Test
    fun `missing packet sender does not create a ghost handle`() {
        val viewer = mock(Player::class.java)
        val adapter =
            PacketEventsGhostAdapter(
                packetSender = { null },
                versionResolver = { error("No packet should be built without a sender") },
            )

        assertNull(adapter.spawnGhost(viewer, Location(null, 1.0, 2.0, 3.0), 1.75))
    }

    @ParameterizedTest
    @MethodSource("versions")
    fun `resolve selects only mapped client versions`(
        version: ClientVersion?,
        expectedIndex: Int?,
    ) {
        assertEquals(expectedIndex, SkinLayersMetadataIndex.resolve(version))
    }

    @ParameterizedTest
    @MethodSource("versions")
    fun `buildMetadata produces the skin layers payload only for mapped versions`(
        version: ClientVersion?,
        expectedIndex: Int?,
    ) {
        assertSkinLayers(SkinLayersMetadataIndex.buildMetadata(version), expectedIndex)
    }

    @ParameterizedTest
    @MethodSource("versions")
    fun `ghost packet sequence preserves spawn and teardown with or without metadata`(
        version: ClientVersion?,
        expectedIndex: Int?,
    ) {
        val viewer = mock(Player::class.java)
        val profile = mock(PlayerProfile::class.java)
        `when`(viewer.name).thenReturn("PreviewViewer")
        `when`(viewer.playerProfile).thenReturn(profile)
        `when`(profile.properties).thenReturn(emptySet())

        val packets = mutableListOf<PacketWrapper<*>>()
        val send: (PacketWrapper<*>) -> Unit = { packet -> packets.add(packet) }
        val adapter =
            PacketEventsGhostAdapter(
                packetSender = { recipient ->
                    assertSame(viewer, recipient)
                    send
                },
                versionResolver = { recipient ->
                    assertSame(viewer, recipient)
                    version
                },
            )
        val scale = 1.75
        val ghost = requireNotNull(adapter.spawnGhost(viewer, Location(null, 1.0, 2.0, 3.0), scale))
        adapter.destroyGhost(viewer, ghost)

        val sequence = packets.iterator()
        val info = assertInstanceOf(WrapperPlayServerPlayerInfoUpdate::class.java, sequence.next())
        val entry = info.entries.single()
        assertEquals(ghost.profileUuid, entry.profileId)
        val spawn = assertInstanceOf(WrapperPlayServerSpawnEntity::class.java, sequence.next())
        assertEquals(ghost.entityId, spawn.entityId)
        assertEquals(ghost.profileUuid, spawn.uuid.orElseThrow())
        if (expectedIndex != null) {
            val metadata =
                assertInstanceOf(WrapperPlayServerEntityMetadata::class.java, sequence.next())
            assertEquals(ghost.entityId, metadata.entityId)
            assertSkinLayers(metadata.entityMetadata, expectedIndex)
        }
        val create = assertInstanceOf(WrapperPlayServerTeams::class.java, sequence.next())
        assertEquals(TeamMode.CREATE, create.teamMode)
        assertEquals(listOf(entry.gameProfile.name), create.players.toList())
        val attributes =
            assertInstanceOf(WrapperPlayServerUpdateAttributes::class.java, sequence.next())
        assertEquals(ghost.entityId, attributes.entityId)
        assertEquals(scale, attributes.properties.single().value)
        val destroy =
            assertInstanceOf(WrapperPlayServerDestroyEntities::class.java, sequence.next())
        assertEquals(ghost.entityId, destroy.entityIds.single())
        val infoRemove =
            assertInstanceOf(WrapperPlayServerPlayerInfoRemove::class.java, sequence.next())
        assertEquals(ghost.profileUuid, infoRemove.profileIds.single())
        val remove = assertInstanceOf(WrapperPlayServerTeams::class.java, sequence.next())
        assertEquals(TeamMode.REMOVE, remove.teamMode)
        assertEquals(create.teamName, remove.teamName)
        assertTrue(remove.players.isEmpty())
        assertTrue(remove.teamInfo.isEmpty)
        assertFalse(sequence.hasNext())
    }

    private fun assertSkinLayers(metadata: List<EntityData<*>>, expectedIndex: Int?) {
        if (expectedIndex == null) {
            assertTrue(metadata.isEmpty())
        } else {
            assertEquals(1, metadata.size)
            val skinLayers = metadata.single()
            assertEquals(expectedIndex, skinLayers.index)
            assertSame(EntityDataTypes.BYTE, skinLayers.type)
            assertEquals(0x7F.toByte(), skinLayers.value)
        }
    }

    companion object {
        @JvmStatic
        fun versions() =
            listOf(
                Arguments.of(
                    ClientVersion.V_1_21,
                    17,
                ), // PacketEvents shares this entry with 1.21.1.
                Arguments.of(ClientVersion.V_1_21_6, 17),
                Arguments.of(ClientVersion.V_1_21_7, 17),
                Arguments.of(ClientVersion.V_1_21_9, 16),
                Arguments.of(ClientVersion.V_1_21_11, 16),
                Arguments.of(ClientVersion.V_26_1, 16),
                Arguments.of(ClientVersion.V_26_2, 16),
                Arguments.of(ClientVersion.V_26_3, 16),
                Arguments.of(ClientVersion.V_26_4, null),
                Arguments.of(null, null),
            )
    }
}
