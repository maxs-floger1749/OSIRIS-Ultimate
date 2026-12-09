package com.osiris.ultimate

import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelFileInstallerTest {
    @Test
    fun successfulCandidateReplacesPreviousModel() = withDirectory { directory ->
        val target = File(directory, "model.gguf").apply { writeText("old-working-model") }
        val result = install(directory, target, load = { true })

        assertTrue(result.candidateLoaded)
        assertFalse(result.previousModelRestored)
        assertEquals("GGUFnew-model", target.readText())
        assertFalse(File(directory, "model.gguf.bak").exists())
    }

    @Test
    fun backupCleanupFailureRollsBackCandidateAndReloadsPreviousModel() = withDirectory { directory ->
        val target = File(directory, "model.gguf").apply { writeText("old-working-model") }
        val backup = File(directory, "model.gguf.bak")
        val loaded = mutableListOf<String>()

        val result = ModelFileInstaller.installAndLoad(
            source = ByteArrayInputStream("GGUFnew-model".toByteArray()),
            target = target,
            temporary = File(directory, "model.gguf.tmp"),
            backup = backup,
            minimumFileSizeBytes = 4,
            unloadCurrent = {},
            loadModel = { path ->
                loaded += File(path).readText()
                true
            },
            deleteBackup = { false }
        )

        assertFalse(result.candidateLoaded)
        assertTrue(result.previousModelRestored)
        assertEquals("old-working-model", target.readText())
        assertEquals(listOf("GGUFnew-model", "old-working-model"), loaded)
        assertFalse(backup.exists())
    }

    @Test
    fun failedCandidateRestoresAndReloadsPreviousModel() = withDirectory { directory ->
        val target = File(directory, "model.gguf").apply { writeText("old-working-model") }
        val loadedPaths = mutableListOf<String>()
        val result = install(directory, target, load = { path ->
            loadedPaths += File(path).readText()
            loadedPaths.last() == "old-working-model"
        })

        assertFalse(result.candidateLoaded)
        assertTrue(result.previousModelRestored)
        assertEquals("old-working-model", target.readText())
        assertEquals(listOf("GGUFnew-model", "old-working-model"), loadedPaths)
        assertFalse(File(directory, "model.gguf.bak").exists())
    }

    @Test
    fun thrownCandidateLoadRestoresPreviousModelAndReportsIt() = withDirectory { directory ->
        val target = File(directory, "model.gguf").apply { writeText("old-working-model") }
        val loadedPaths = mutableListOf<String>()
        val result = install(directory, target, load = { path ->
            loadedPaths += File(path).readText()
            if (loadedPaths.last() == "GGUFnew-model") {
                throw IllegalStateException("native loader failed")
            }
            true
        })

        assertFalse(result.candidateLoaded)
        assertTrue(result.previousModelRestored)
        assertEquals("old-working-model", target.readText())
        assertEquals(listOf("GGUFnew-model", "old-working-model"), loadedPaths)
        assertNotNull(result.failureMessage)
    }

    @Test
    fun thrownPreviousModelReloadIsNotReportedAsRestored() = withDirectory { directory ->
        val target = File(directory, "model.gguf").apply { writeText("old-working-model") }
        val loadedPaths = mutableListOf<String>()

        val result = install(directory, target, load = { path ->
            loadedPaths += File(path).readText()
            if (loadedPaths.last() == "GGUFnew-model") {
                false
            } else {
                throw IllegalStateException("previous model reload failed")
            }
        })

        assertFalse(result.candidateLoaded)
        assertFalse(result.previousModelRestored)
        assertEquals("old-working-model", target.readText())
        assertEquals(listOf("GGUFnew-model", "old-working-model"), loadedPaths)
        assertNotNull(result.failureMessage)
    }

    @Test
    fun invalidHeaderDoesNotTouchPreviousModelOrRuntime() = withDirectory { directory ->
        val target = File(directory, "model.gguf").apply { writeText("old-working-model") }
        var unloadCalls = 0
        var loadCalls = 0

        val failure = runCatching {
            ModelFileInstaller.installAndLoad(
                source = ByteArrayInputStream("NOPEcandidate".toByteArray()),
                target = target,
                temporary = File(directory, "model.gguf.tmp"),
                backup = File(directory, "model.gguf.bak"),
                minimumFileSizeBytes = 4,
                unloadCurrent = { unloadCalls++ },
                loadModel = { loadCalls++; true }
            )
        }.exceptionOrNull()

        assertTrue(failure is java.io.IOException)
        assertEquals("old-working-model", target.readText())
        assertEquals(0, unloadCalls)
        assertEquals(0, loadCalls)
    }


    @Test
    fun interruptedInstallWithBackupOnlyRestoresPreviousModelBeforeNewInstall() = withDirectory { directory ->
        val target = File(directory, "model.gguf")
        val backup = File(directory, "model.gguf.bak").apply { writeText("old-working-model") }
        val loaded = mutableListOf<String>()

        val result = ModelFileInstaller.installAndLoad(
            source = ByteArrayInputStream("GGUFnew-model".toByteArray()),
            target = target,
            temporary = File(directory, "model.gguf.tmp"),
            backup = backup,
            minimumFileSizeBytes = 4,
            unloadCurrent = {},
            loadModel = { path ->
                loaded += File(path).readText()
                true
            }
        )

        assertTrue(result.candidateLoaded)
        assertEquals(listOf("old-working-model", "GGUFnew-model"), loaded)
        assertEquals("GGUFnew-model", target.readText())
        assertFalse(backup.exists())
    }

    @Test
    fun interruptedInstallWithCandidateAndBackupPrefersRecoveringPreviousModel() = withDirectory { directory ->
        val target = File(directory, "model.gguf").apply { writeText("interrupted-candidate") }
        val backup = File(directory, "model.gguf.bak").apply { writeText("old-working-model") }
        val loaded = mutableListOf<String>()

        val result = ModelFileInstaller.installAndLoad(
            source = ByteArrayInputStream("GGUFnext-model".toByteArray()),
            target = target,
            temporary = File(directory, "model.gguf.tmp"),
            backup = backup,
            minimumFileSizeBytes = 4,
            unloadCurrent = {},
            loadModel = { path ->
                loaded += File(path).readText()
                true
            }
        )

        assertTrue(result.candidateLoaded)
        assertEquals(listOf("old-working-model", "GGUFnext-model"), loaded)
        assertEquals("GGUFnext-model", target.readText())
        assertFalse(backup.exists())
    }

    private fun install(
        directory: File,
        target: File,
        load: (String) -> Boolean
    ): ModelFileInstaller.Result = ModelFileInstaller.installAndLoad(
        source = ByteArrayInputStream("GGUFnew-model".toByteArray()),
        target = target,
        temporary = File(directory, "model.gguf.tmp"),
        backup = File(directory, "model.gguf.bak"),
        minimumFileSizeBytes = 4,
        unloadCurrent = {},
        loadModel = load
    )

    private inline fun withDirectory(block: (File) -> Unit) {
        val directory = Files.createTempDirectory("osiris-model-install").toFile()
        try {
            block(directory)
        } finally {
            directory.deleteRecursively()
        }
    }
}
