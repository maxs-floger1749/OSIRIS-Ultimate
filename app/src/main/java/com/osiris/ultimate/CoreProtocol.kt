package com.osiris.ultimate

import org.json.JSONObject

/**
 * Android implementation of shared/contracts/v1 request/response envelopes.
 * Payload values are data only; this class never interprets them as commands.
 */
object CoreProtocol {
    const val SCHEMA_VERSION = "1.0"
    const val MAX_ENVELOPE_BYTES = 1_048_576

    private val requestIdPattern = Regex("^[A-Za-z0-9._:-]{1,128}$")
    private val operationPattern = Regex("^[a-z][a-z0-9_.-]{0,63}$")

    class ProtocolException(message: String) : IllegalArgumentException(message)

    fun newRequest(requestId: String, operation: String, payload: JSONObject): JSONObject {
        val request = JSONObject()
            .put("schema_version", SCHEMA_VERSION)
            .put("request_id", requestId)
            .put("operation", operation)
            .put("payload", payload)
        return parseRequest(request)
    }

    /** Mirrors the Python reference: unknown envelope keys are ignored. */
    fun parseRequest(value: JSONObject): JSONObject {
        checkSize(value, "request")
        if (value.optString("schema_version") != SCHEMA_VERSION) {
            throw ProtocolException("unsupported schema_version")
        }
        val requestId = value.opt("request_id")
        if (requestId !is String || !requestIdPattern.matches(requestId)) {
            throw ProtocolException("request_id must be 1-128 safe identifier characters")
        }
        val operation = value.opt("operation")
        if (operation !is String || !operationPattern.matches(operation)) {
            throw ProtocolException("operation must be a 1-64 character lowercase operation name")
        }
        val payload = value.opt("payload")
        if (payload !is JSONObject) {
            throw ProtocolException("payload must be a JSON object")
        }
        return JSONObject()
            .put("schema_version", SCHEMA_VERSION)
            .put("request_id", requestId)
            .put("operation", operation)
            .put("payload", payload)
            .also { checkSize(it, "request") }
    }

    fun success(requestId: String, result: Any): JSONObject {
        validateRequestId(requestId)
        if (result === JSONObject.NULL) {
            throw ProtocolException("success result must not be null")
        }
        return JSONObject()
            .put("schema_version", SCHEMA_VERSION)
            .put("request_id", requestId)
            .put("status", "ok")
            .put("result", result)
            .also { checkSize(it, "response") }
    }

    fun failure(requestId: String, code: String, message: String): JSONObject {
        validateRequestId(requestId)
        if (code.length !in 1..64) {
            throw ProtocolException("error code must be 1-64 characters")
        }
        if (message.length !in 1..512) {
            throw ProtocolException("error message must be 1-512 characters")
        }
        return JSONObject()
            .put("schema_version", SCHEMA_VERSION)
            .put("request_id", requestId)
            .put("status", "error")
            .put("error", JSONObject().put("code", code).put("message", message))
            .also { checkSize(it, "response") }
    }

    fun validateResponse(value: JSONObject): JSONObject {
        checkSize(value, "response")
        if (value.optString("schema_version") != SCHEMA_VERSION) {
            throw ProtocolException("unsupported schema_version")
        }
        val status = value.opt("status")
        val allowedKeys = if (status == "ok") {
            setOf("schema_version", "request_id", "status", "result")
        } else {
            setOf("schema_version", "request_id", "status", "error")
        }
        if (value.keys().asSequence().any { it !in allowedKeys }) {
            throw ProtocolException("response contains unknown envelope fields")
        }
        validateRequestId(value.opt("request_id") as? String ?: "")
        when (status) {
            "ok" -> {
                if (!value.has("result") || value.opt("result") === JSONObject.NULL || value.has("error")) {
                    throw ProtocolException("success response must contain only result")
                }
            }
            "error" -> {
                if (!value.has("error") || value.has("result")) {
                    throw ProtocolException("error response must contain only error")
                }
                val error = value.opt("error")
                if (error !is JSONObject ||
                    error.length() != 2 ||
                    error.opt("code") !is String ||
                    (error.optString("code").length !in 1..64) ||
                    error.opt("message") !is String ||
                    (error.optString("message").length !in 1..512)
                ) {
                    throw ProtocolException("error must contain a valid code and message")
                }
            }
            else -> throw ProtocolException("status must be ok or error")
        }
        return value
    }

    private fun validateRequestId(value: String) {
        if (!requestIdPattern.matches(value)) {
            throw ProtocolException("request_id must be 1-128 safe identifier characters")
        }
    }

    private fun checkSize(value: JSONObject, label: String) {
        val bytes = try {
            value.toString().toByteArray(Charsets.UTF_8).size
        } catch (_: Exception) {
            throw ProtocolException("$label must contain JSON-compatible values")
        }
        if (bytes > MAX_ENVELOPE_BYTES) {
            throw ProtocolException("$label exceeds the 1 MiB size limit")
        }
    }
}
