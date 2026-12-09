package com.osiris.ultimate

import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream

/**
 * Installs a candidate GGUF without sacrificing the last working model.
 *
 * The candidate is copied and structurally checked before the current file is
 * moved aside. Runtime compatibility is then checked by the supplied loader.
 * A failed load restores the previous file and reports whether it was reloaded.
 */
internal object ModelFileInstaller {
    data class Result(
        val candidateLoaded: Boolean,
        val previousModelRestored: Boolean,
        val failureMessage: String? = null
    )

    fun installAndLoad(
        source: InputStream,
        target: File,
        temporary: File,
        backup: File,
        minimumFileSizeBytes: Long,
        unloadCurrent: () -> Unit,
        loadModel: (String) -> Boolean,
        deleteBackup: (File) -> Boolean = { it.delete() }
    ): Result {
        require(minimumFileSizeBytes >= 4L) { "Minimum GGUF size must be at least four bytes." }
        val parent = target.absoluteFile.parentFile
            ?: throw IOException("Model target has no parent directory.")
        if (temporary.absoluteFile.parentFile != parent || backup.absoluteFile.parentFile != parent) {
            throw IOException("Model staging files must share the target directory.")
        }
        if (!parent.exists() && !parent.mkdirs()) {
            throw IOException("Unable to create model directory.")
        }
        // A backup means a previous install was interrupted after preserving the
        // working model. Recover it before accepting or deleting any new candidate.
        recoverInterruptedInstall(target, backup, unloadCurrent, loadModel)
        if (temporary.exists() && !temporary.delete()) {
            throw IOException("Unable to clear stale temporary model.")
        }

        try {
            source.use { input ->
                FileOutputStream(temporary).use { output ->
                    input.copyTo(output)
                    output.fd.sync()
                }
            }

            if (temporary.length() < minimumFileSizeBytes) {
                throw IOException("Model file is smaller than the configured minimum.")
            }
            val validHeader = FileInputStream(temporary).use { input ->
                val magic = ByteArray(4)
                input.read(magic) == magic.size &&
                    magic.contentEquals(byteArrayOf(0x47, 0x47, 0x55, 0x46))
            }
            if (!validHeader) throw IOException("Selected file is not a GGUF model.")

            val hadPreviousModel = target.exists()
            if (hadPreviousModel && !target.renameTo(backup)) {
                throw IOException("Unable to preserve the previous model.")
            }

            var candidateInstalled = false
            try {
                unloadCurrent()
                if (!temporary.renameTo(target)) {
                    throw IOException("Unable to move the candidate model into place.")
                }
                candidateInstalled = true

                if (loadModel(target.absolutePath)) {
                    // A leftover backup is interpreted as an interrupted install
                    // on the next launch. Never report success while it can still
                    // roll back a candidate that was already accepted by JNI.
                    if (backup.exists() && !deleteBackup(backup)) {
                        throw IOException("Unable to finalize model installation backup cleanup.")
                    }
                    return Result(candidateLoaded = true, previousModelRestored = false)
                }

                unloadCurrent()
                if (target.exists() && !target.delete()) {
                    throw IOException("Unable to remove the rejected candidate model.")
                }
                candidateInstalled = false

                if (!hadPreviousModel) {
                    return Result(
                        candidateLoaded = false,
                        previousModelRestored = false,
                        failureMessage = "Candidate model was rejected by the native runtime."
                    )
                }
                if (!backup.renameTo(target)) {
                    throw IOException("Candidate failed and the previous model could not be restored.")
                }
                val restored = loadModel(target.absolutePath)
                return Result(
                    candidateLoaded = false,
                    previousModelRestored = restored,
                    failureMessage = "Candidate model was rejected by the native runtime."
                )
            } catch (failure: Exception) {
                if (candidateInstalled) {
                    runCatching { unloadCurrent() }
                    if (target.exists()) target.delete()
                }
                // A file being present is not proof that the native runtime loaded it.
                // Report restoration only after loadModel returns true.
                var previousRestored = false
                if (hadPreviousModel && backup.exists() && !target.exists()) {
                    if (backup.renameTo(target)) {
                        previousRestored = runCatching { loadModel(target.absolutePath) }.getOrDefault(false)
                    } else {
                        failure.addSuppressed(IOException("Unable to restore the previous model backup."))
                    }
                }
                return Result(
                    candidateLoaded = false,
                    previousModelRestored = previousRestored,
                    failureMessage = failure.message ?: failure.javaClass.simpleName
                )
            }
        } finally {
            if (temporary.exists()) temporary.delete()
        }
    }

    private fun recoverInterruptedInstall(
        target: File,
        backup: File,
        unloadCurrent: () -> Unit,
        loadModel: (String) -> Boolean
    ) {
        if (!backup.exists()) return

        unloadCurrent()
        if (target.exists() && !target.delete()) {
            throw IOException("Unable to remove an interrupted candidate model.")
        }
        if (!backup.renameTo(target)) {
            throw IOException("Unable to restore the previous model after an interrupted installation.")
        }
        if (!loadModel(target.absolutePath)) {
            throw IOException("Previous model file was recovered, but the native runtime could not reload it.")
        }
    }
}
