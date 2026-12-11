package com.osiris.ultimate

/** Phone actions are explicit and only prepare Android's dialer or message composer. */
internal sealed class PhoneAction {
    data class Dial(val number: String) : PhoneAction()
    data class Sms(val number: String, val message: String) : PhoneAction()
}

internal object PhoneActionResolver {
    const val MAX_SMS_CHARS = 1_000

    private val dialPrefixes = listOf("позвони ", "набери номер ", "call ")
    private val smsPrefixes = listOf("отправь смс ", "напиши смс ", "смс ")
    private val smsPayloadPattern = Regex("^([+0-9][+0-9() -]{3,24})\\s+(.+)$")

    fun resolve(input: String): PhoneAction? {
        val command = input.trim()
        val lower = command.lowercase()
        val smsPrefix = smsPrefixes.firstOrNull(lower::startsWith)
        if (smsPrefix != null) {
            val payload = command.drop(smsPrefix.length).trim()
            val match = smsPayloadPattern.matchEntire(payload) ?: return null
            val number = normalizeNumber(match.groupValues[1]) ?: return null
            val message = match.groupValues[2].trim()
            if (message.isEmpty() || message.length > MAX_SMS_CHARS || message.any(Char::isISOControl)) return null
            return PhoneAction.Sms(number, message)
        }

        val dialPrefix = dialPrefixes.firstOrNull(lower::startsWith) ?: return null
        val numberText = command.drop(dialPrefix.length).trim()
        val number = normalizeNumber(numberText) ?: return null
        return PhoneAction.Dial(number)
    }

    private fun normalizeNumber(value: String): String? {
        val compact = value.filterNot { it.isWhitespace() || it == '-' || it == '(' || it == ')' }
        if (!compact.matches(Regex("^\\+?[0-9]{5,15}$"))) return null
        return compact
    }
}
