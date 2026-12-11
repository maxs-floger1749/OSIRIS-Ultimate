package com.osiris.ultimate

import android.content.Context
import android.security.KeyPairGeneratorSpec
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Calendar
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.security.auth.x500.X500Principal

/** Device-only hybrid encryption. The RSA private key never leaves Android Keystore. */
internal class GitHubTokenStore(context: Context) {
    private val appContext = context.applicationContext
    private val file = File(appContext.noBackupFilesDir, "github_credential.bin")
    private val alias = "osiris_github_token_key"
    private val random = SecureRandom()

    @Synchronized
    fun save(token: String) {
        require(token.length in 20..512 && token.none(Char::isWhitespace)) {
            "Токен должен содержать 20–512 символов без пробелов."
        }
        val aes = ByteArray(32).also(random::nextBytes)
        try {
            val nonce = ByteArray(12).also(random::nextBytes)
            val encrypted = Cipher.getInstance("AES/GCM/NoPadding").run {
                init(Cipher.ENCRYPT_MODE, SecretKeySpec(aes, "AES"), GCMParameterSpec(128, nonce))
                doFinal(token.toByteArray(Charsets.UTF_8))
            }
            val wrappedKey = Cipher.getInstance("RSA/ECB/PKCS1Padding").run {
                init(Cipher.ENCRYPT_MODE, getOrCreateKeyPair().public)
                doFinal(aes)
            }
            val bytes = ByteArrayOutputStream().also { buffer ->
                DataOutputStream(buffer).use { out ->
                    out.writeInt(1)
                    out.writeInt(wrappedKey.size)
                    out.write(wrappedKey)
                    out.write(nonce)
                    out.writeInt(encrypted.size)
                    out.write(encrypted)
                }
            }.toByteArray()
            val temp = File(file.parentFile, "${file.name}.tmp")
            val backup = File(file.parentFile, "${file.name}.bak")
            temp.outputStream().use { output -> output.write(bytes); output.fd.sync() }
            if (backup.exists() && !backup.delete()) {
                temp.delete()
                throw IllegalStateException("Не удалось подготовить резервную копию защищённых данных.")
            }
            val hadPrevious = file.exists()
            if (hadPrevious && !file.renameTo(backup)) {
                temp.delete()
                throw IllegalStateException("Не удалось сохранить предыдущие защищённые данные.")
            }
            if (!temp.renameTo(file)) {
                if (hadPrevious && !backup.renameTo(file)) {
                    throw IllegalStateException("Не удалось сохранить новые данные или восстановить предыдущие.")
                }
                temp.delete()
                throw IllegalStateException("Не удалось сохранить защищённые данные.")
            }
            backup.delete()
        } finally {
            aes.fill(0)
        }
    }

    @Synchronized
    fun read(): String? {
        val backup = File(file.parentFile, "${file.name}.bak")
        if (!file.exists() && backup.exists() && !backup.renameTo(file)) {
            throw IllegalStateException("Не удалось восстановить резервную копию защищённых данных.")
        }
        if (!file.exists()) return null
        val input = DataInputStream(ByteArrayInputStream(file.readBytes()))
        require(input.readInt() == 1) { "Неизвестный формат защищённых данных." }
        val wrappedSize = input.readInt()
        require(wrappedSize in 128..1024) { "Повреждённый ключ GitHub." }
        val wrapped = ByteArray(wrappedSize).also(input::readFully)
        val nonce = ByteArray(12).also(input::readFully)
        val encryptedSize = input.readInt()
        require(encryptedSize in 16..1024 && encryptedSize <= input.available()) { "Повреждённый токен GitHub." }
        val encrypted = ByteArray(encryptedSize).also(input::readFully)
        require(input.available() == 0) { "Лишние данные в хранилище GitHub." }
        val aes = Cipher.getInstance("RSA/ECB/PKCS1Padding").run {
            init(Cipher.DECRYPT_MODE, getOrCreateKeyPair().private)
            doFinal(wrapped)
        }
        return try {
            Cipher.getInstance("AES/GCM/NoPadding").run {
                init(Cipher.DECRYPT_MODE, SecretKeySpec(aes, "AES"), GCMParameterSpec(128, nonce))
                String(doFinal(encrypted), Charsets.UTF_8)
            }
        } finally {
            aes.fill(0)
        }
    }

    @Synchronized
    fun clear() {
        file.delete()
        File(file.parentFile, "${file.name}.tmp").delete()
        File(file.parentFile, "${file.name}.bak").delete()
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (keyStore.containsAlias(alias)) keyStore.deleteEntry(alias)
    }

    private fun getOrCreateKeyPair(): KeyPair {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (keyStore.containsAlias(alias)) {
            val certificate = keyStore.getCertificate(alias)
            val privateKey = keyStore.getKey(alias, null) as java.security.PrivateKey
            return KeyPair(certificate.publicKey, privateKey)
        }
        val start = Calendar.getInstance()
        val end = Calendar.getInstance().apply { add(Calendar.YEAR, 20) }
        val spec = KeyPairGeneratorSpec.Builder(appContext)
            .setAlias(alias)
            .setSubject(X500Principal("CN=OSIRIS GitHub credential"))
            .setSerialNumber(BigInteger.ONE)
            .setStartDate(start.time)
            .setEndDate(end.time)
            .build()
        return KeyPairGenerator.getInstance("RSA", "AndroidKeyStore").run {
            initialize(spec)
            generateKeyPair()
        }
    }
}
