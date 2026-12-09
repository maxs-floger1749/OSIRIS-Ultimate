package com.osiris.ultimate

import org.junit.Assert.assertEquals
import org.junit.Test

class MemoryFactPolicyTest {

    @Test
    fun normalizesWhitespace() {
        assertEquals(
            "Предпочитаю краткие ответы",
            MemoryFactPolicy.normalize("  Предпочитаю   краткие\n ответы  ")
        )
    }

    @Test
    fun rejectsBlankFacts() {
        assertEquals(
            MemoryFactPolicy.Validation.INVALID,
            MemoryFactPolicy.validate(MemoryFactPolicy.normalize("  \n "))
        )
    }

    @Test
    fun enforcesMaximumFactLength() {
        assertEquals(
            MemoryFactPolicy.Validation.VALID,
            MemoryFactPolicy.validate("x".repeat(MemoryFactPolicy.MAX_FACT_LENGTH))
        )
        assertEquals(
            MemoryFactPolicy.Validation.TOO_LONG,
            MemoryFactPolicy.validate("x".repeat(MemoryFactPolicy.MAX_FACT_LENGTH + 1))
        )
    }

    @Test
    fun rejectsCredentialsAndPaymentAuthenticationData() {
        listOf(
            "мой пароль: hunter2",
            "API key = abc123",
            "CVV 123",
            "номер карты 4111111111111111",
            "Bearer abc.def.ghi",
            "refresh_token=abc123",
            "приватный ключ: abc123",
            "client_secret=abc123"
        ).forEach { fact ->
            assertEquals(
                fact,
                MemoryFactPolicy.Validation.SENSITIVE,
                MemoryFactPolicy.validate(fact)
            )
        }
    }

    @Test
    fun persistedFactsAreRevalidatedBeforeEnteringModelContext() {
        assertEquals(true, MemoryFactPolicy.isPersistable("Предпочитаю русский язык", 10L, 10L))
        assertEquals(false, MemoryFactPolicy.isPersistable("password=hunter2", 10L, 11L))
        assertEquals(false, MemoryFactPolicy.isPersistable("Обычная заметка", -1L, 0L))
        assertEquals(false, MemoryFactPolicy.isPersistable("Обычная заметка", 20L, 10L))
    }

    @Test
    fun allowsOrdinaryPersonalPreferences() {
        assertEquals(
            MemoryFactPolicy.Validation.VALID,
            MemoryFactPolicy.validate("Предпочитаю ответы на русском языке")
        )
    }
}
