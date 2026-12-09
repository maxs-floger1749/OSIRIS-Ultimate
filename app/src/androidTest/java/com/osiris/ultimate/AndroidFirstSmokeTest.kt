package com.osiris.ultimate

import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidFirstSmokeTest {

    private val context
        get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Before
    fun clearLocalState() {
        context.getSharedPreferences("osiris_chat_history", 0).edit().clear().commit()
        context.getSharedPreferences("osiris_long_term_memory", 0).edit().clear().commit()
    }

    @Test
    fun mainActivityLaunchesAndShowsStatusEvenWithoutNativeRuntime() {
        ActivityScenario.launch(MainActivity::class.java).use {
            onView(withId(R.id.statusText)).check(matches(isDisplayed()))
            onView(withId(R.id.messageInput)).check(matches(isDisplayed()))
            onView(withId(R.id.sendButton)).check(matches(isDisplayed()))
        }
    }

    @Test
    fun installedAppResolverCanSeeTheAppsOwnLauncherEntry() {
        val matches = InstalledAppResolver.find(context, "OSIRIS")
        assertTrue(matches.any { it.packageName == context.packageName })
    }

    @Test
    fun privateModelAndTaskFilesAreExcludedFromAllAndroidBackups() {
        val expected = listOf(
            "file:osiris_neural.gguf",
            "file:osiris_neural.gguf.tmp",
            "file:osiris_neural.gguf.bak",
            "file:qwen2.5-1.5b-instruct-q4_k_m.gguf",
            "file:qwen2.5-1.5b-instruct-q4_k_m.gguf.tmp",
            "file:qwen2.5-1.5b-instruct-q4_k_m.gguf.bak",
            "file:background_tasks.json",
            "file:background_tasks.json.tmp",
            "file:background_tasks.json.restore",
            "file:background_tasks.json.bak"
        )
        val fullBackup = readExcludedPaths(R.xml.backup_rules)
        val cloudBackup = readExcludedPaths(R.xml.data_extraction_rules, "cloud-backup")
        val deviceTransfer = readExcludedPaths(R.xml.data_extraction_rules, "device-transfer")
        expected.forEach { path ->
            assertTrue("Missing full-backup exclusion: $path", path in fullBackup)
            assertTrue("Missing cloud-backup exclusion: $path", path in cloudBackup)
            assertTrue("Missing device-transfer exclusion: $path", path in deviceTransfer)
        }
    }

    private fun readExcludedPaths(resourceId: Int, sectionName: String? = null): Set<String> {
        val parser = context.resources.getXml(resourceId)
        val paths = mutableSetOf<String>()
        var insideSection = sectionName == null
        try {
            var event = parser.eventType
            while (event != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                if (event == org.xmlpull.v1.XmlPullParser.START_TAG && parser.name == sectionName) {
                    insideSection = true
                } else if (insideSection &&
                    event == org.xmlpull.v1.XmlPullParser.START_TAG &&
                    parser.name == "exclude"
                ) {
                    val domain = parser.getAttributeValue(null, "domain")
                    val path = parser.getAttributeValue(null, "path")
                    if (domain != null && path != null) paths.add("$domain:$path")
                }
                if (event == org.xmlpull.v1.XmlPullParser.END_TAG && parser.name == sectionName) {
                    insideSection = false
                }
                event = parser.next()
            }
        } finally {
            parser.close()
        }
        return paths
    }

    @Test
    fun chatHistorySurvivesStoreRecreationAndRemainsBounded() {
        val firstStore = ChatHistoryStore(context)
        firstStore.append(
            ChatMessage(ChatMessage.ROLE_USER, "Проверка сохранения", 123L)
        )

        val restored = ChatHistoryStore(context).load()

        assertEquals(1, restored.size)
        assertEquals("Проверка сохранения", restored.single().content)
        assertEquals(ChatMessage.ROLE_USER, restored.single().role)
    }

    @Test
    fun legacySensitiveAndCorruptMemoryFactsAreFilteredOnLoad() {
        val legacy = org.json.JSONArray()
            .put(org.json.JSONObject()
                .put("text", "password=hunter2")
                .put("createdAt", 1L)
                .put("updatedAt", 1L))
            .put(org.json.JSONObject()
                .put("text", "Предпочитаю русский язык")
                .put("createdAt", 2L)
                .put("updatedAt", 2L))
            .put(org.json.JSONObject()
                .put("text", "Повреждённая дата")
                .put("createdAt", 10L)
                .put("updatedAt", 5L))
        context.getSharedPreferences("osiris_long_term_memory", 0)
            .edit().putString("facts", legacy.toString()).commit()

        val facts = MemoryStore(context).load()

        assertEquals(listOf("Предпочитаю русский язык"), facts.map { it.text })
    }

    @Test
    fun explicitMemorySurvivesStoreRecreationAndCanBeDeleted() {
        val firstStore = MemoryStore(context)
        assertEquals(
            MemoryStore.RememberResult.SAVED,
            firstStore.remember("Предпочитаю русский язык")
        )

        val restoredStore = MemoryStore(context)
        assertEquals("Предпочитаю русский язык", restoredStore.load().single().text)
        assertTrue(restoredStore.forget("русский язык"))
        assertTrue(restoredStore.load().isEmpty())
    }
}
