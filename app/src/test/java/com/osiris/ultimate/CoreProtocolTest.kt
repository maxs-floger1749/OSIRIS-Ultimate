package com.osiris.ultimate

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreProtocolTest {

    @Test
    fun createsAndParsesRequestEnvelope() {
        val payload = JSONObject().put("text", "Привет")
        val request = CoreProtocol.newRequest("req-1", "chat.send", payload)
        assertEquals("1.0", request.getString("schema_version"))
        assertEquals("chat.send", CoreProtocol.parseRequest(request).getString("operation"))
        assertEquals("Привет", request.getJSONObject("payload").getString("text"))
    }

    @Test
    fun ignoresUnknownEnvelopeFieldsButPreservesPayloadExtensions() {
        val request = JSONObject()
            .put("schema_version", "1.0")
            .put("request_id", "r1")
            .put("operation", "chat.send")
            .put("payload", JSONObject().put("extension", true))
            .put("future_field", "ignored")
        val parsed = CoreProtocol.parseRequest(request)
        assertFalse(parsed.has("future_field"))
        assertTrue(parsed.getJSONObject("payload").getBoolean("extension"))
    }

    @Test
    fun acceptsTheSharedCrossPlatformRequestFixture() {
        val fixture = javaClass.classLoader!!
            .getResource("request-valid.json")!!
            .readText()
        val parsed = CoreProtocol.parseRequest(JSONObject(fixture))
        assertEquals("fixture-chat-001", parsed.getString("request_id"))
        assertEquals("Привет, OSIRIS", parsed.getJSONObject("payload").getString("text"))
        assertTrue(parsed.getJSONObject("payload").has("client_extension"))
        assertFalse(parsed.has("future_envelope_field"))
    }

    @Test
    fun rejectsTheSharedUnsupportedVersionFixture() {
        val fixture = javaClass.classLoader!!
            .getResource("request-invalid-version.json")!!
            .readText()
        assertThrows(CoreProtocol.ProtocolException::class.java) {
            CoreProtocol.parseRequest(JSONObject(fixture))
        }
    }

    @Test
    fun rejectsUnsupportedSchemaAndMalformedIdentifiers() {
        val request = JSONObject()
            .put("schema_version", "2.0")
            .put("request_id", "r1")
            .put("operation", "chat.send")
            .put("payload", JSONObject())
        assertThrows(CoreProtocol.ProtocolException::class.java) {
            CoreProtocol.parseRequest(request)
        }
        assertThrows(CoreProtocol.ProtocolException::class.java) {
            CoreProtocol.newRequest("../bad", "chat.send", JSONObject())
        }
        assertThrows(CoreProtocol.ProtocolException::class.java) {
            CoreProtocol.newRequest("r1", "../shell", JSONObject())
        }
    }

    @Test
    fun rejectsNonObjectPayloadAndOversizedEnvelope() {
        val malformed = JSONObject()
            .put("schema_version", "1.0")
            .put("request_id", "r1")
            .put("operation", "chat.send")
            .put("payload", "not-an-object")
        assertThrows(CoreProtocol.ProtocolException::class.java) {
            CoreProtocol.parseRequest(malformed)
        }
        assertThrows(CoreProtocol.ProtocolException::class.java) {
            CoreProtocol.newRequest("r1", "chat.send", JSONObject().put("text", "x".repeat(1_048_600)))
        }
    }

    @Test
    fun createsAndValidatesSuccessAndErrorResponses() {
        val success = CoreProtocol.success("r1", JSONObject().put("reply", "готово"))
        assertEquals("ok", CoreProtocol.validateResponse(success).getString("status"))

        val failure = CoreProtocol.failure("r1", "MODEL_MISSING", "Модель не загружена")
        val validated = CoreProtocol.validateResponse(failure)
        assertEquals("MODEL_MISSING", validated.getJSONObject("error").getString("code"))
    }

    @Test
    fun acceptsTheSharedCrossPlatformResponseFixtures() {
        val success = CoreProtocol.validateResponse(JSONObject(loadFixture("response-valid.json")))
        assertEquals("ok", success.getString("status"))
        assertEquals("fixture-response-ok-001", success.getString("request_id"))

        val failure = CoreProtocol.validateResponse(JSONObject(loadFixture("response-error.json")))
        assertEquals("error", failure.getString("status"))
        assertEquals("MODEL_MISSING", failure.getJSONObject("error").getString("code"))
    }

    @Test
    fun rejectsTheSharedInvalidResponseFixtures() {
        listOf(
            "response-invalid-ambiguous.json",
            "response-invalid-error.json"
        ).forEach { fixture ->
            assertThrows(CoreProtocol.ProtocolException::class.java) {
                CoreProtocol.validateResponse(JSONObject(loadFixture(fixture)))
            }
        }
    }

    private fun loadFixture(name: String): String =
        javaClass.classLoader!!.getResource(name)!!.readText()

    @Test
    fun rejectsAmbiguousAndMalformedResponses() {
        val ambiguous = JSONObject()
            .put("schema_version", "1.0")
            .put("request_id", "r1")
            .put("status", "ok")
            .put("result", "done")
            .put("error", JSONObject().put("code", "E").put("message", "bad"))
        assertThrows(CoreProtocol.ProtocolException::class.java) {
            CoreProtocol.validateResponse(ambiguous)
        }
        assertThrows(CoreProtocol.ProtocolException::class.java) {
            CoreProtocol.failure("r1", "E", "")
        }

        val nullResult = JSONObject()
            .put("schema_version", "1.0")
            .put("request_id", "r1")
            .put("status", "ok")
            .put("result", JSONObject.NULL)
        assertEquals(
            JSONObject.NULL,
            CoreProtocol.validateResponse(nullResult).get("result")
        )
        val nullableSuccess = CoreProtocol.success("r1", null)
        assertTrue(nullableSuccess.has("result"))
        assertEquals(JSONObject.NULL, CoreProtocol.validateResponse(nullableSuccess).get("result"))

        val unknownField = CoreProtocol.success("r1", "ok").put("future", true)
        assertThrows(CoreProtocol.ProtocolException::class.java) {
            CoreProtocol.validateResponse(unknownField)
        }
    }
}
