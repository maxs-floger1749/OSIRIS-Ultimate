package com.osiris.ultimate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AndroidCoreGatewayTest {
    @Test
    fun csvAnalystRequestUsesVersionedSharedEnvelope() {
        val request = AndroidCoreGateway.createCsvAnalysisRequest(
            "sales.csv",
            "amount;region\n12,5;west"
        )
        val decoded = AndroidCoreGateway.readCsvAnalysisRequest(request)
        assertEquals(AndroidCoreGateway.ANALYST_CSV_ANALYZE, request.getString("operation"))
        assertEquals("sales.csv", decoded.sourceName)
        assertEquals("amount;region\n12,5;west", decoded.csvText)
        assertEquals(request.getString("request_id"), decoded.requestId)
    }

    @Test
    fun csvAnalystRejectsEmptyOversizedAndWrongOperationRequests() {
        assertThrows(CoreProtocol.ProtocolException::class.java) {
            AndroidCoreGateway.createCsvAnalysisRequest("empty.csv", "")
        }
        assertThrows(CoreProtocol.ProtocolException::class.java) {
            AndroidCoreGateway.createCsvAnalysisRequest(
                "large.csv",
                "x".repeat(CsvAnalyzer.MAX_INPUT_CHARS + 1)
            )
        }
        val chatRequest = AndroidCoreGateway.createChatRequest("hello")
        assertThrows(CoreProtocol.ProtocolException::class.java) {
            AndroidCoreGateway.readCsvAnalysisRequest(chatRequest)
        }
    }
}
