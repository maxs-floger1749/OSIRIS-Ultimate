package com.osiris.ultimate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DeviceActionResolverTest {
    @Test
    fun resolvesSupportedRussianAndEnglishSettingsCommands() {
        assertEquals(DeviceActionResolver.Action.WIFI, DeviceActionResolver.resolve("Открой настройки Wi-Fi"))
        assertEquals(DeviceActionResolver.Action.BLUETOOTH, DeviceActionResolver.resolve("настройки блютуз"))
        assertEquals(DeviceActionResolver.Action.LOCATION, DeviceActionResolver.resolve("Открой настройку геолокация."))
        assertEquals(DeviceActionResolver.Action.BATTERY, DeviceActionResolver.resolve("открой настройки аккумулятор!"))
        assertEquals(DeviceActionResolver.Action.ACCESSIBILITY, DeviceActionResolver.resolve("открой настройки специальные возможности"))
    }

    @Test
    fun rejectsUnrecognizedOrUnprefixedRequests() {
        assertNull(DeviceActionResolver.resolve("включи Wi-Fi"))
        assertNull(DeviceActionResolver.resolve("открой приложение банка"))
        assertNull(DeviceActionResolver.resolve("удали все приложения"))
        assertNull(DeviceActionResolver.resolve("настройки wifi и bluetooth"))
    }

    @Test
    fun englishAliasesAreLocaleIndependent() {
        val previous = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("tr-TR"))
            assertEquals(
                DeviceActionResolver.Action.WIFI,
                DeviceActionResolver.resolve("открой настройки WIFI")
            )
        } finally {
            java.util.Locale.setDefault(previous)
        }
    }

    @Test
    fun mapsOnlyToKnownAndroidSettingsActions() {
        DeviceActionResolver.Action.values().forEach { action ->
            assertEquals("android.settings.", action.settingsAction.substring(0, 17))
        }
    }
}
