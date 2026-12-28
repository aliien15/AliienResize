package com.aliiensmp.aliienResize

import be.seeseemelk.mockbukkit.MockBukkit
import com.aliiensmp.aliienResize.commands.AdminCommands
import com.aliiensmp.aliienResize.config.Messages
import com.aliiensmp.aliienResize.config.Settings
import com.aliiensmp.core.config.ConfigManager
import com.aliiensmp.core.lib.boostedyaml.YamlDocument
import com.aliiensmp.core.utils.MessageUtils
import java.io.File
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import org.bukkit.Location
import org.bukkit.entity.Player
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockStatic
import org.mockito.Mockito.spy
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`

class AdminPreviewLocationTest : PluginFixture() {
    enum class Target(
        val path: String,
        val execute: (AdminCommands, Player) -> Unit,
        val runtimeLocation: () -> LocationValues,
    ) {
        NPC(
            "preview.npc",
            AdminCommands::onSetPreviewNpc,
            {
                LocationValues(
                    Settings.PREVIEW_NPC_WORLD,
                    Settings.PREVIEW_NPC_X,
                    Settings.PREVIEW_NPC_Y,
                    Settings.PREVIEW_NPC_Z,
                    Settings.PREVIEW_NPC_YAW,
                    Settings.PREVIEW_NPC_PITCH,
                )
            },
        ),
        SPAWN(
            "preview.spawn",
            AdminCommands::onSetPreviewSpawn,
            {
                LocationValues(
                    Settings.PREVIEW_SPAWN_WORLD,
                    Settings.PREVIEW_SPAWN_X,
                    Settings.PREVIEW_SPAWN_Y,
                    Settings.PREVIEW_SPAWN_Z,
                    Settings.PREVIEW_SPAWN_YAW,
                    Settings.PREVIEW_SPAWN_PITCH,
                )
            },
        ),
    }

    data class LocationValues(
        val world: String?,
        val x: Double,
        val y: Double,
        val z: Double,
        val yaw: Double,
        val pitch: Double,
    )

    @AfterEach
    fun restorePreviewSettings() {
        ConfigManager.bindConfig(config("settings"), Settings)
    }

    @ParameterizedTest
    @EnumSource(Target::class)
    fun `save updates only the selected preview location in memory and on disk`(target: Target) {
        val other = Target.entries.single { it != target }
        val originalOther = other.runtimeLocation()
        val world = MockBukkit.getMock()!!.addSimpleWorld("preview-arena")
        val position = Location(world, -3.25, 72.5, 14.75, 120.5f, -23.25f)
        val expected = LocationValues(world.name, -3.25, 72.5, 14.75, 120.5, -23.25)
        val sender = mock(Player::class.java)
        `when`(sender.location).thenReturn(position)
        `when`(sender.uniqueId).thenReturn(UUID.randomUUID())

        val document = spy(settings)
        `when`(plugin.settingsFile).thenReturn(document)
        val saved = CompletableFuture<Unit>()
        doAnswer { invocation ->
                try {
                    invocation.callRealMethod().also { saved.complete(Unit) }
                } catch (error: Throwable) {
                    saved.completeExceptionally(error)
                    throw error
                }
            }
            .`when`(document)
            .save()

        target.execute(AdminCommands(plugin), sender)

        assertEquals(expected, target.runtimeLocation())
        assertEquals(originalOther, other.runtimeLocation())
        assertEquals(expected, readLocation(document, target.path))
        saved.get(5, TimeUnit.SECONDS)
        val persisted = YamlDocument.create(File(directory, "settings.yml"))
        assertEquals(expected, readLocation(persisted, target.path))
        assertEquals(originalOther, readLocation(persisted, other.path))
    }

    @ParameterizedTest
    @EnumSource(Target::class)
    fun `missing world reports failure without updating settings`(target: Target) {
        val sender = mock(Player::class.java)
        `when`(sender.location).thenReturn(Location(null, 1.0, 2.0, 3.0))
        val document = mock(YamlDocument::class.java)
        `when`(plugin.settingsFile).thenReturn(document)
        val original = Target.entries.map { it.runtimeLocation() }

        mockStatic(MessageUtils::class.java).use { messages ->
            target.execute(AdminCommands(plugin), sender)
            messages.verify {
                MessageUtils.send(sender, Messages.PREFIX, Messages.PREVIEW_FAIL_ADMIN)
            }
        }

        verifyNoInteractions(document)
        assertEquals(original, Target.entries.map { it.runtimeLocation() })
    }

    private fun readLocation(document: YamlDocument, path: String) =
        LocationValues(
            document.getString("$path.world"),
            document.getDouble("$path.x"),
            document.getDouble("$path.y"),
            document.getDouble("$path.z"),
            document.getDouble("$path.yaw"),
            document.getDouble("$path.pitch"),
        )
}
