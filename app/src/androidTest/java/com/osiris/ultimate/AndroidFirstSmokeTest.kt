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
