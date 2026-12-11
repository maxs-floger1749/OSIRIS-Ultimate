package com.osiris.ultimate

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatHistoryPolicyTest {
    @Test
    fun boundsOversizedMessagesBeforePersistence() {
        val message = ChatMessage(ChatMessage.ROLE_ASSISTANT, "x".repeat(ChatHistoryPolicy.MAX_MESSAGE_CHARS + 10), 1L)
        val bounded = ChatHistoryPolicy.boundForStorage(message)
        assertEquals(ChatHistoryPolicy.MAX_MESSAGE_CHARS, bounded?.content?.length)
        assertTrue(bounded?.content?.endsWith("…") == true)
    }

    @Test
    fun rejectsUnsupportedRolesAndBlankMessages() {
        assertNull(ChatHistoryPolicy.boundForStorage(ChatMessage("system", "instruction", 1L)))
        assertNull(ChatHistoryPolicy.boundForStorage(ChatMessage(ChatMessage.ROLE_USER, "  ", 1L)))
    }

    @Test
    fun retainsNewestMessagesWithinAggregateBudget() {
        val messages = (1..5).map { index ->
            ChatMessage(
                if (index % 2 == 0) ChatMessage.ROLE_ASSISTANT else ChatMessage.ROLE_USER,
                index.toString().repeat(30_000),
                index.toLong()
            )
        }
        val selected = ChatHistoryPolicy.selectRecent(messages)
        assertEquals(messages.drop(1), selected)
        assertTrue(selected.sumOf { it.content.length } <= ChatHistoryPolicy.MAX_TOTAL_CHARS)
    }

    @Test
    fun skipsInvalidAndOversizedStoredRecords() {
        val messages = listOf(
            ChatMessage("system", "not a chat turn", 1L),
            ChatMessage(ChatMessage.ROLE_USER, "x".repeat(ChatHistoryPolicy.MAX_MESSAGE_CHARS + 1), 2L),
            ChatMessage(ChatMessage.ROLE_ASSISTANT, "valid", 3L)
        )
        assertEquals(listOf(messages.last()), ChatHistoryPolicy.selectRecent(messages))
    }
}
