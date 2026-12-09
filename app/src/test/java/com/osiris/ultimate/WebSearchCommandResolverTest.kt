package com.osiris.ultimate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WebSearchCommandResolverTest {
    @Test
    fun resolvesExplicitRussianSearchCommands() {
        assertEquals("погода в Берлине", WebSearchCommandResolver.resolve("Найди в интернете погода в Берлине"))
        assertEquals("документация Kotlin", WebSearchCommandResolver.resolve("поищи в сети документация Kotlin"))
    }

    @Test
    fun resolvesExplicitEnglishSearchCommands() {
        assertEquals("Android WorkManager", WebSearchCommandResolver.resolve("Search web Android WorkManager"))
        assertEquals("Kotlin coroutines", WebSearchCommandResolver.resolve("SEARCH ONLINE Kotlin coroutines"))
    }

    @Test
    fun rejectsOrdinaryQuestionsAndAmbiguousCommands() {
        assertNull(WebSearchCommandResolver.resolve("какая погода в Берлине"))
        assertNull(WebSearchCommandResolver.resolve("найди погода"))
        assertNull(WebSearchCommandResolver.resolve("search web"))
        assertNull(WebSearchCommandResolver.resolve(""))
    }

    @Test
    fun rejectsOversizedAndControlCharacterQueries() {
        assertNull(WebSearchCommandResolver.resolve("найди в интернете " + "x".repeat(301)))
        assertNull(WebSearchCommandResolver.resolve("найди в интернете строка\nинъекция"))
    }

    @Test
    fun trimsQueryAndEnforcesMaximumLength() {
        assertEquals("OSIRIS", WebSearchCommandResolver.resolve("  найди в интернете   OSIRIS  "))
        assertEquals("x".repeat(300), WebSearchCommandResolver.resolve("найди в интернете " + "x".repeat(300)))
    }
}
