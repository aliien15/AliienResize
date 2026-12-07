package com.aliiensmp.aliienResize

import be.seeseemelk.mockbukkit.MockBukkit
import be.seeseemelk.mockbukkit.ServerMock
import com.aliiensmp.aliienResize.config.Confirmation
import com.aliiensmp.aliienResize.config.Messages
import com.aliiensmp.aliienResize.config.Settings
import com.aliiensmp.aliienResize.config.Sizes
import com.aliiensmp.aliienResize.economy.CurrencyManager
import com.aliiensmp.core.config.ConfigManager
import com.aliiensmp.core.lib.boostedyaml.YamlDocument
import com.aliiensmp.core.menu.MenuHolder
import io.papermc.paper.threadedregions.scheduler.EntityScheduler
import io.papermc.paper.threadedregions.scheduler.ScheduledTask
import java.io.File
import java.util.function.Consumer
import java.util.logging.Logger
import net.kyori.adventure.text.Component
import org.bukkit.entity.Player
import org.bukkit.event.inventory.InventoryClickEvent
import org.bukkit.inventory.InventoryHolder
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.io.TempDir
import org.mockito.Mockito.any
import org.mockito.Mockito.eq
import org.mockito.Mockito.isNull
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

abstract class PluginFixture {
    @TempDir lateinit var directory: File
    protected val plugin = mock(AliienResize::class.java)
    protected val player by lazy { MockBukkit.getMock()!!.addPlayer() }
    protected lateinit var settings: YamlDocument
    protected lateinit var currencies: CurrencyManager

    protected fun config(name: String): YamlDocument {
        val file = File(directory, "$name.yml")
        javaClass.getResourceAsStream("/$name.yml")!!.use { file.writeBytes(it.readBytes()) }
        return YamlDocument.create(file)
    }

    @BeforeEach
    fun start() {
        // This MockBukkit version only implements string inventory titles.
        MockBukkit.mock(
            object : ServerMock() {
                @Suppress("DEPRECATION") // Bridge to MockBukkit’s implemented overload.
                override fun createInventory(owner: InventoryHolder?, size: Int, title: Component) =
                    createInventory(owner, size, title.toString())
            }
        )
        settings = config("settings")
        ConfigManager.bindConfig(config("messages"), Messages)
        ConfigManager.bindConfig(settings, Settings)
        Settings.loadDynamicData(settings)
        ConfigManager.bindConfig(config("main-menu"), Sizes)
        ConfigManager.bindConfig(config("confirmation-menu"), Confirmation)
        `when`(plugin.logger).thenReturn(Logger.getAnonymousLogger())
        `when`(plugin.dataFolder).thenReturn(directory)
        `when`(plugin.settingsFile).thenReturn(settings)
        currencies = CurrencyManager(plugin)
        `when`(plugin.currencyManager).thenReturn(currencies)
    }

    @AfterEach
    fun stop() {
        Settings.loadDynamicData(config("settings"))
        Sizes.SIZES_BY_ID.clear()
        Sizes.SIZE_MENU_ITEMS.clear()
        Sizes.ACTION_ITEMS_BY_PAGE.clear()
        Confirmation.CONFIRMATION_MENU_ITEMS.clear()
        MockBukkit.unmock()
    }

    protected fun immediateScheduler(): EntityScheduler {
        val scheduler = mock(EntityScheduler::class.java)
        `when`(scheduler.run(eq(plugin), any(), isNull())).thenAnswer {
            it.getArgument<Consumer<ScheduledTask>>(1).accept(mock(ScheduledTask::class.java))
            null
        }
        return scheduler
    }

    protected fun exampleSizes(): YamlDocument =
        YamlDocument.create(File(directory, "example-sizes.yml")).apply {
            set("sizes.sprite.scale", 0.73)
            set("sizes.sprite.permission", "resize.test.sprite")
            set("sizes.sprite.gui.name", "Forest Sprite")
            set("sizes.Titan.scale", 1.83)
        }

    protected fun loadSizes(sizes: YamlDocument = exampleSizes()) {
        Sizes.loadFromConfigs(sizes, config("main-menu"), plugin)
    }

    protected fun click(viewer: Player, slot: Int) {
        val holder = viewer.openInventory.topInventory.holder as MenuHolder
        holder.gui.items.getValue(slot).action().accept(mock(InventoryClickEvent::class.java))
    }
}
