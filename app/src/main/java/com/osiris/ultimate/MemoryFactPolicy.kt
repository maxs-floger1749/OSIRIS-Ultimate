package com.osiris.ultimate

/** Pure validation rules shared by the local memory store and unit tests. */
internal object MemoryFactPolicy {

    const val MAX_FACT_LENGTH = 500

    enum class Validation {
        VALID,
        INVALID,
        TOO_LONG,
        SENSITIVE
    }

    private val sensitivePattern = Regex(
        "(?i)(password|парол[ья]|passcode|пин-код|pin\\s*code|api[_ -]?key|secret[_ -]?key|access[_ -]?token|токен доступа|cvv|cvc|номер карты|card number)"
    )

    fun normalize(rawText: String): String =
        rawText.trim().replace(Regex("\\s+"), " ")

    fun validate(fact: String): Validation = when {
        fact.isBlank() -> Validation.INVALID
        fact.length > MAX_FACT_LENGTH -> Validation.TOO_LONG
        sensitivePattern.containsMatchIn(fact) -> Validation.SENSITIVE
        else -> Validation.VALID
    }
}
