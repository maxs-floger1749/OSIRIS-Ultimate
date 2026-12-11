package com.osiris.ultimate

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AndroidCoreDispatcherTest {

    @Test
    fun dispatchesChatThroughTheCoreBoundaryAndPreservesRequestId() {
        var received = ""
        val dispatcher = AndroidCoreDispatcher(
            chatHandler = { text -> received = text; "Ответ: $text" },
            csvHandler = { _, _ -> error("CSV handler must not run") }
        )
        val request = AndroidCoreGateway.createChatRequest("Привет")

        val response = CoreProtocol.validateResponse(dispatcher.dispatch(request))

        assertEquals("Привет", received)
        assertEquals(request.getString("request_id"), response.getString("request_id"))
        assertEquals("ok", response.getString("status"))
        assertEquals("Ответ: Привет", response.getJSONObject("result").getString("text"))
    }

    @Test
    fun dispatchesCsvThroughTheCoreBoundary() {
        val dispatcher = AndroidCoreDispatcher(
            chatHandler = { error("Chat handler must not run") },
            csvHandler = { name, csv -> "$name:${csv.lines().size}" }
        )
        val request = AndroidCoreGateway.createCsvAnalysisRequest("data.csv", "a,b\n1,2")

        val response = CoreProtocol.validateResponse(dispatcher.dispatch(request))

        assertEquals("data.csv:2", response.getJSONObject("result").getString("report"))
    }

    @Test
    fun returnsStructuredErrorsForUnsupportedOperationsAndHandlerFailures() {
        val dispatcher = AndroidCoreDispatcher(
            chatHandler = { throw IllegalStateException("model unavailable") },
            csvHandler = { _, _ -> "" }
        )
        val unsupported = CoreProtocol.newRequest("r-unsupported", "device.shell", JSONObject())
        val unsupportedResponse = CoreProtocol.validateResponse(dispatcher.dispatch(unsupported))
        assertEquals("UNSUPPORTED_OPERATION", unsupportedResponse.getJSONObject("error").getString("code"))

        val chatFailure = dispatcher.dispatch(AndroidCoreGateway.createChatRequest("hello"))
        assertEquals("CHAT_HANDLER_FAILED", chatFailure.getJSONObject("error").getString("code"))
        assertEquals("model unavailable", chatFailure.getJSONObject("error").getString("message"))
    }

    @Test
    fun rejectsMalformedRequestEnvelopeBeforeDispatch() {
        val dispatcher = AndroidCoreDispatcher({ it }, { _, csv -> csv })
        val malformed = JSONObject().put("schema_version", "9.0")
        assertThrows(CoreProtocol.ProtocolException::class.java) {
            dispatcher.dispatch(malformed)
        }
    }
}
