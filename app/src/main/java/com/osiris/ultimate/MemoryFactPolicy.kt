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
        "(?i)(password|парол[ья]|passcode|пин-код|pin\\s*code|api[_ -]?key|secret[_ -]?key|client[_ -]?secret|private[_ -]?key|приватн[а-яё]* ключ|access[_ -]?token|refresh[_ -]?token|bearer\\s+|токен доступа|секретн[а-яё]* ключ|cvv|cvc|номер карты|card number|bank card|банковск[а-яё]* карт)"
    )

    fun normalize(rawText: String): String =
        rawText.trim().replace(Regex("\\s+"), " ")

    fun validate(fact: String): Validation = when {
        fact.isBlank() -> Validation.INVALID
        fact.length > MAX_FACT_LENGTH -> Validation.TOO_LONG
        sensitivePattern.containsMatchIn(fact) -> Validation.SENSITIVE
        else -> Validation.VALID
    }

    /** Revalidate persisted records too; older app versions may have stored secrets. */
    fun isPersistable(text: String, createdAt: Long, updatedAt: Long): Boolean =
        validate(text) == Validation.VALID &&
            createdAt >= 0L &&
            updatedAt >= createdAt
}
