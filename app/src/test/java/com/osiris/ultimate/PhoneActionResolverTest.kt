package com.osiris.ultimate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhoneActionResolverTest {
    @Test
    fun resolvesDialCommandsAndNormalizesSeparators() {
        assertEquals(PhoneAction.Dial("+491234567890"), PhoneActionResolver.resolve("позвони +49 123 456 7890"))
        assertEquals(PhoneAction.Dial("1234567"), PhoneActionResolver.resolve("набери номер 123-45-67"))
        assertEquals(PhoneAction.Dial("1234567"), PhoneActionResolver.resolve("CALL (123) 4567"))
    }

    @Test
    fun resolvesSmsCommandsWithoutSendingAnything() {
        assertEquals(
            PhoneAction.Sms("+491234567890", "Буду через 10 минут"),
            PhoneActionResolver.resolve("отправь смс +49 123 456 7890 Буду через 10 минут")
        )
        assertEquals(
            PhoneAction.Sms("1234567", "Привет"),
            PhoneActionResolver.resolve("смс 1234567 Привет")
        )
    }

    @Test
    fun rejectsInvalidNumbersAndAmbiguousCommands() {
        assertNull(PhoneActionResolver.resolve("позвони"))
        assertNull(PhoneActionResolver.resolve("позвони 123"))
        assertNull(PhoneActionResolver.resolve("позвони +12345abc"))
        assertNull(PhoneActionResolver.resolve("отправь смс +491234567890"))
        assertNull(PhoneActionResolver.resolve("отправь смс +491234567890 "))
    }

    @Test
    fun rejectsOversizedAndControlCharacterSms() {
        assertNull(PhoneActionResolver.resolve("смс 1234567 " + "x".repeat(1_001)))
        assertNull(PhoneActionResolver.resolve("смс 1234567 первая\nвторая"))
    }
}
