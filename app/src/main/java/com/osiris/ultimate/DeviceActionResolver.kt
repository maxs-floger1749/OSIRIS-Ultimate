package com.osiris.ultimate

import java.util.Locale

/** Safe, explicit allowlist of Android settings destinations. */
internal object DeviceActionResolver {
    enum class Action(val displayName: String, val settingsAction: String) {
        WIFI("Wi-Fi", "android.settings.WIFI_SETTINGS"),
        BLUETOOTH("Bluetooth", "android.settings.BLUETOOTH_SETTINGS"),
        LOCATION("Местоположение", "android.settings.LOCATION_SOURCE_SETTINGS"),
        DISPLAY("Экран", "android.settings.DISPLAY_SETTINGS"),
        SOUND("Звук", "android.settings.SOUND_SETTINGS"),
        BATTERY("Батарея", "android.settings.BATTERY_SAVER_SETTINGS"),
        APPS("Приложения", "android.settings.APPLICATION_SETTINGS"),
        SECURITY("Безопасность", "android.settings.SECURITY_SETTINGS"),
        DATE_TIME("Дата и время", "android.settings.DATE_SETTINGS"),
        ACCESSIBILITY("Специальные возможности", "android.settings.ACCESSIBILITY_SETTINGS"),
        GENERAL("Общие настройки", "android.settings.SETTINGS")
    }

    private val aliases = mapOf(
        "wi-fi" to Action.WIFI, "wifi" to Action.WIFI, "вайфай" to Action.WIFI, "вай-фай" to Action.WIFI,
        "bluetooth" to Action.BLUETOOTH, "блютуз" to Action.BLUETOOTH,
        "местоположение" to Action.LOCATION, "геолокация" to Action.LOCATION,
        "экран" to Action.DISPLAY, "дисплей" to Action.DISPLAY,
        "звук" to Action.SOUND, "громкость" to Action.SOUND,
        "батарея" to Action.BATTERY, "аккумулятор" to Action.BATTERY, "энергосбережение" to Action.BATTERY,
        "приложения" to Action.APPS, "приложений" to Action.APPS,
        "безопасность" to Action.SECURITY,
        "дата и время" to Action.DATE_TIME, "время" to Action.DATE_TIME,
        "специальные возможности" to Action.ACCESSIBILITY,
        "общие" to Action.GENERAL, "системы" to Action.GENERAL
    )

    fun resolve(message: String): Action? {
        val normalized = message.trim().lowercase(Locale.ROOT)
            .replace(Regex("\\s+"), " ")
            .removeSuffix(".")
            .removeSuffix("!")
        val prefixes = listOf("открой настройки ", "открой настройку ", "настройки ")
        val target = prefixes.firstNotNullOfOrNull { prefix ->
            normalized.takeIf { it.startsWith(prefix) }?.removePrefix(prefix)
        } ?: return null
        return aliases[target.trim()]
    }
}
