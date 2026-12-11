package com.osiris.ultimate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppLaunchCommandResolverTest {
    @Test
    fun acceptsExplicitRussianAndEnglishLaunchCommands() {
        assertEquals("Chrome", AppLaunchCommandResolver.resolve("Открой приложение Chrome"))
        assertEquals("Камера", AppLaunchCommandResolver.resolve("запусти приложение Камера!"))
        assertEquals("Maps", AppLaunchCommandResolver.resolve("launch app Maps"))
    }

    @Test
    fun rejectsAmbiguousOrUnboundedCommands() {
        assertNull(AppLaunchCommandResolver.resolve("открой настройки"))
        assertNull(AppLaunchCommandResolver.resolve("удали приложение Chrome"))
        assertNull(AppLaunchCommandResolver.resolve("открой приложение"))
        assertNull(AppLaunchCommandResolver.resolve("открой приложение " + "x".repeat(81)))
    }
}
