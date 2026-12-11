package com.osiris.ultimate

import kotlinx.coroutines.CancellationException

/**
 * Isolates an optional research provider without swallowing coroutine cancellation.
 * A failed source can be reported while other providers continue independently.
 */
internal inline fun <T> runResearchSource(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (error: Exception) {
    Result.failure(error)
}
