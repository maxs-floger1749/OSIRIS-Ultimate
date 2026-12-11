package com.osiris.ultimate

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * Uses Android's on-device recognition service only. No network recognizer
 * fallback is attempted: devices without an installed Russian offline model
 * receive a clear error instead of silently sending audio to a server.
 */
internal class OfflineSpeechInput(
    context: Context,
    private val onResult: (String) -> Unit,
    private val onError: (String) -> Unit
) {
    private val appContext = context.applicationContext
    private var recognizer: SpeechRecognizer? = null

    fun start(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            onError("Офлайн-распознавание речи доступно начиная с Android 12.")
            return false
        }
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(appContext)) {
            onError("На устройстве нет службы офлайн-распознавания. Установите русский офлайн-пакет речи в настройках Android.")
            return false
        }

        return runCatching {
            val active = recognizer ?: SpeechRecognizer
                .createOnDeviceSpeechRecognizer(appContext)
                .also { created ->
                    created.setRecognitionListener(listener)
                    recognizer = created
                }

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ru-RU")
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            }
            active.startListening(intent)
            true
        }.getOrElse {
            onError("Не удалось запустить офлайн-распознавание: ${it.message ?: "ошибка службы"}")
            false
        }
    }

    fun stop() {
        recognizer?.stopListening()
    }

    fun destroy() {
        recognizer?.cancel()
        recognizer?.destroy()
        recognizer = null
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) = Unit
        override fun onBeginningOfSpeech() = Unit
        override fun onRmsChanged(rmsdB: Float) = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit
        override fun onPartialResults(partialResults: Bundle?) = Unit

        override fun onResults(results: Bundle?) {
            val text = results
                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()
                ?.trim()
            if (text.isNullOrBlank()) onError("Речь не распознана.")
            else onResult(text)
        }

        override fun onError(error: Int) {
            val message = when (error) {
                SpeechRecognizer.ERROR_AUDIO -> "Ошибка аудиозаписи."
                SpeechRecognizer.ERROR_CLIENT -> "Ошибка клиента распознавания речи."
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Нет разрешения на микрофон."
                SpeechRecognizer.ERROR_NETWORK,
                SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Служба попыталась использовать сеть; сетевой fallback отключён."
                SpeechRecognizer.ERROR_NO_MATCH -> "Не удалось распознать речь."
                SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Распознаватель уже занят."
                SpeechRecognizer.ERROR_SERVER -> "Ошибка локальной службы распознавания."
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "Не обнаружена речь."
                else -> "Ошибка распознавания речи (код $error)."
            }
            onError(message)
        }
    }
}
