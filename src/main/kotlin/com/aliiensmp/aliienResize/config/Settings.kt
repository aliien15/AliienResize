package com.aliiensmp.aliienResize.config

import com.aliiensmp.aliienResize.config.data.CustomCurrency
import com.aliiensmp.core.config.Key
import com.aliiensmp.core.lib.boostedyaml.YamlDocument
import com.aliiensmp.core.utils.sounds.CustomSound
import com.aliiensmp.core.utils.sounds.SoundUtils
import java.util.Locale

object Settings {

    @Key("debug-mode") var DEBUG_MODE = false

    @Key("check-for-updates") var CHECK_FOR_UPDATES = true

    @Key("hooks.placeholder-api.enabled") var HOOK_PAPI = true

    @Key("sounds.enabled") var SOUNDS_ENABLED = true

    @Key("sounds.click") private var RAW_SOUND_CLICK = "UI_BUTTON_CLICK:1.0:1.0"

    @Key("sounds.success") private var RAW_SOUND_SUCCESS = "ENTITY_PLAYER_LEVELUP:1.0:1.0"

    @Key("sounds.error") private var RAW_SOUND_ERROR = "ENTITY_VILLAGER_NO:1.0:1.0"

    @Key("sounds.clear") private var RAW_SOUND_CLEAR = "ENTITY_EXPERIENCE_ORB_PICKUP:1.0:0.5"

    @Key("purchase-logging.enabled") var LOGGING_ENABLED = true

    @Key("purchase-logging.file-name") var LOGGING_FILE = "logs.txt"

    @Key("confirmation-menu.enabled") var CONFIRMATION_MENU_ENABLED = true

    var SCALE_MIN = 0.5

    var SCALE_MAX = 2.0

    @Key("preview.enabled") var PREVIEW_ENABLED = false

    @Key("preview.max-distance") var PREVIEW_MAX_DISTANCE = 50.0

    @Key("preview.npc.x") var PREVIEW_NPC_X = 0.0

    @Key("preview.npc.y") var PREVIEW_NPC_Y = 0.0

    @Key("preview.npc.z") var PREVIEW_NPC_Z = 0.0

    @Key("preview.npc.pitch") var PREVIEW_NPC_PITCH = 0.0

    @Key("preview.npc.yaw") var PREVIEW_NPC_YAW = 0.0

    @Key("preview.npc.world") var PREVIEW_NPC_WORLD = "example"

    @Key("preview.spawn.x") var PREVIEW_SPAWN_X = 0.0

    @Key("preview.spawn.y") var PREVIEW_SPAWN_Y = 0.0

    @Key("preview.spawn.z") var PREVIEW_SPAWN_Z = 0.0

    @Key("preview.spawn.pitch") var PREVIEW_SPAWN_PITCH = 0.0

    @Key("preview.spawn.yaw") var PREVIEW_SPAWN_YAW = 0.0

    @Key("preview.spawn.world") var PREVIEW_SPAWN_WORLD = "example"

    val BLACKLISTED_WORLDS = mutableSetOf<String>()
    val CUSTOM_CURRENCIES = mutableMapOf<String, CustomCurrency>()

    val CLICK_SOUND: CustomSound?
        get() = SoundUtils.parse(RAW_SOUND_CLICK)

    val SUCCESS_SOUND: CustomSound?
        get() = SoundUtils.parse(RAW_SOUND_SUCCESS)

    val ERROR_SOUND: CustomSound?
        get() = SoundUtils.parse(RAW_SOUND_ERROR)

    val CLEAR_SOUND: CustomSound?
        get() = SoundUtils.parse(RAW_SOUND_CLEAR)

    fun loadDynamicData(config: YamlDocument) {
        CUSTOM_CURRENCIES.clear()
        BLACKLISTED_WORLDS.clear()

        BLACKLISTED_WORLDS.addAll(config.getStringList("blacklisted-worlds"))

        config.getSection("hooks.custom-economy.currencies")?.let { section ->
            section.getRoutesAsStrings(false).forEach { currencyId ->
                val balancePlaceholder = section.getString("$currencyId.balance-placeholder", "")
                val withdrawCommand = section.getString("$currencyId.withdraw-command", "")

                CUSTOM_CURRENCIES[currencyId.lowercase(Locale.ROOT)] =
                    CustomCurrency(balancePlaceholder, withdrawCommand)
            }
        }

        val minSetScaleValue = config.getDouble("scale.min", 0.5)
        SCALE_MIN = if (minSetScaleValue == -1.0) 0.0 else minSetScaleValue

        val maxSetScaleValue = config.getDouble("scale.max", 2.0)
        SCALE_MAX = if (maxSetScaleValue == -1.0) Double.MAX_VALUE else maxSetScaleValue
    }
}
