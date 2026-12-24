package probe

import com.aliiensmp.aliienResize.AliienResize
import com.aliiensmp.aliienResize.config.Confirmation
import com.aliiensmp.aliienResize.config.Sizes
import com.aliiensmp.aliienResize.database.options.SQLite
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.logging.Level
import org.bukkit.Bukkit
import org.bukkit.configuration.file.YamlConfiguration
import org.bukkit.plugin.java.JavaPlugin

/** Packaged separately in CI. Runs against the exact shaded JAR distributed to users. */
class ResizeProbe : JavaPlugin() {
    override fun onEnable() {
        server.globalRegionScheduler.run(this) {
            try {
                val resize = server.pluginManager.getPlugin("AliienResize") as AliienResize
                check(resize.isEnabled)
                check(server.commandMap.getCommand("resize") != null)
                val expectedScale = verifySizes(File(resize.dataFolder, "sizes.yml"))
                check(Confirmation.CONFIRMATION_MENU_ITEMS.isNotEmpty())
                check(resize.databaseProvider is SQLite)
                val world = server.worlds.first()
                val location =
                    world.spawnLocation.add(0.5, 1.0, 0.5).apply {
                        yaw = 90f
                        pitch = -45f
                    }
                server.regionScheduler.run(this, location) {
                    try {
                        verifyResizeAndPackets(location, expectedScale)
                        verifyPersistence(resize, expectedScale)
                    } catch (failure: Throwable) {
                        finish(failure)
                    }
                }
            } catch (failure: Throwable) {
                finish(failure)
            }
        }
    }

    private fun verifyPersistence(resize: AliienResize, expectedScale: Double) {
        val id = UUID.randomUUID()
        resize.playerDataService.getPlayerData(id).scale = expectedScale
        resize.playerDataService
            .savePlayer(id)
            .thenCompose { saved ->
                check(saved)
                resize.databaseProvider.loadScale(id)
            }
            .orTimeout(30, TimeUnit.SECONDS)
            .whenComplete { scale, error ->
                finish(
                    error
                        ?: if (scale == expectedScale) null
                        else IllegalStateException("Expected $expectedScale, loaded $scale")
                )
            }
    }

    private fun finish(failure: Throwable?) {
        if (failure != null) logger.log(Level.SEVERE, "Compatibility probe failed", failure)
        val folia =
            try {
                Class.forName("io.papermc.paper.threadedregions.RegionizedServer")
                true
            } catch (_: ClassNotFoundException) {
                false
            }
        val folder = Files.createDirectories(dataFolder.toPath())
        val result =
            """{"success":${failure == null},"minecraft":"${Bukkit.getMinecraftVersion()}","folia":$folia,"resizeAndPackets":${failure == null}}"""
        val temporary = Files.writeString(folder.resolve("result.tmp"), result)
        Files.move(temporary, folder.resolve("result.json"), StandardCopyOption.ATOMIC_MOVE)
    }
}

// Read the server's file independently of the plugin's in-memory caches.
internal fun verifySizes(file: File): Double {
    val config = YamlConfiguration().apply { load(file) }
    val section = checkNotNull(config.getConfigurationSection("sizes")) { "Missing sizes section" }
    val expected =
        section.getKeys(false).associate { key ->
            key.lowercase() to section.getDouble("$key.scale", 1.0)
        }
    check(expected.isNotEmpty()) { "No configured sizes to test" }
    check(Sizes.SIZES_BY_ID.mapValues { it.value.scale } == expected) {
        "Loaded sizes differ from sizes.yml"
    }
    check(
        Sizes.SIZE_MENU_ITEMS.size == expected.size &&
            Sizes.SIZE_MENU_ITEMS.associate { it.id to it.scale } == expected
    ) {
        "Menu sizes differ from sizes.yml"
    }
    check(Sizes.SIZE_MENU_ITEMS.all { it.availableItem.hasItemMeta() })
    return expected.values.first()
}
