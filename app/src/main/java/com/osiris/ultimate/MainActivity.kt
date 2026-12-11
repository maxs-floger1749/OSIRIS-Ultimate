
package com.osiris.ultimate

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.provider.OpenableColumns
import android.provider.Settings
import android.os.Bundle
import android.os.Build
import android.system.Os
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.EditText
import android.text.InputType
import android.text.util.Linkify
import android.text.method.LinkMovementMethod
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.osiris.ultimate.databinding.ActivityMainBinding
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private var _binding: ActivityMainBinding? = null
    private val binding get() = checkNotNull(_binding)

    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "osiris-app-io").apply { isDaemon = true }
    }
    private val taskExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "osiris-task-commands").apply { isDaemon = true }
    }
    private lateinit var chatHistoryStore: ChatHistoryStore
    private lateinit var memoryStore: MemoryManager
    private lateinit var coreDispatcher: AndroidCoreDispatcher
    private lateinit var chatService: AndroidChatService
    private val githubTokenStore by lazy { GitHubTokenStore(applicationContext) }
    private var pendingResearchTaskId: String? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var speechInput: OfflineSpeechInput? = null
    private var speechListening = false

    @Volatile
    private var nativeLoaded = false

    @Volatile
    private var modelReady = false

    private var activeModelLabel = "Модель не выбрана"

    private val llamaBridge by lazy { LlamaBridge() }

    private val modelRuntime: LocalModelRuntime by lazy {
        LlamaCppModelRuntime(
            llamaBridge::loadModelNative,
            llamaBridge::generateNative,
            llamaBridge::unloadModelNative
        )
    }

    @Volatile
    private var loading = false

    @Volatile
    private var closing = false

    @Volatile
    private var historyReady = false

    @Volatile
    private var generating = false

    private val modelPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri != null) {
                copyAndLoadModel(uri)
            }
        }

    private val csvPicker =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri != null) analyzeCsv(uri)
        }

    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { _ ->
            pendingResearchTaskId?.let { taskId ->
                pendingResearchTaskId = null
                BackgroundTaskScheduler(application).enqueue(taskId, requiresNetwork = true)
            }
        }
    private val microphonePermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                startSpeechRecognition()
            } else {
                addMessage("Для голосового ввода необходимо разрешение на микрофон.", false)
                binding.statusText.text = "OSIRIS • Готов"
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        _binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        chatHistoryStore = ChatHistoryStore(applicationContext)
        memoryStore = MemoryManager(applicationContext)
        chatService = AndroidChatService(
            loadFacts = memoryStore::load,
            loadRecentMessages = chatHistoryStore::load,
            generate = modelRuntime::generate
        )
        coreDispatcher = AndroidCoreDispatcher(
            chatHandler = chatService::respond,
            csvHandler = { sourceName, csvText ->
                CsvAnalyzer.analyze(sourceName, csvText).toDisplayText()
            }
        )
        tts = TextToSpeech(this, this)
        speechInput = OfflineSpeechInput(
            context = this,
            onResult = { spokenText ->
                speechListening = false
                if (_binding != null && !closing) {
                    binding.messageInput.setText(spokenText)
                    binding.messageInput.setSelection(spokenText.length)
                    binding.statusText.text = "OSIRIS • Готов"
                    submitMessage(spokenText)
                }
            },
            onError = { message ->
                speechListening = false
                if (_binding != null && !closing) {
                    binding.statusText.text = "OSIRIS • Готов"
                    addMessage(message, false)
                }
            }
        )

        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or
                    WindowInsetsCompat.Type.displayCutout()
            )

            binding.appbar.setPadding(0, bars.top, 0, 0)
            view.setPadding(bars.left, 0, bars.right, bars.bottom)
            insets
        }

        nativeLoaded = try {
            LlamaBridge.loadLibrary()
            true
        } catch (error: UnsatisfiedLinkError) {
            false
        }

        binding.statusText.text = if (nativeLoaded) {
            "OSIRIS • JNI подключён"
        } else {
            "OSIRIS • Ошибка JNI"
        }

        binding.statusText.setOnClickListener {
            openModelPicker()
        }

        binding.tasksButton.setOnClickListener {
            TaskManagementDialog(this).show()
        }

        binding.sendButton.setOnClickListener {
            val message = binding.messageInput.text.toString().trim()
            submitMessage(message)
        }

        binding.csvButton.setOnClickListener {
            if (loading || generating || closing || !historyReady) return@setOnClickListener
            csvPicker.launch(arrayOf("*/*"))
        }

        binding.voiceButton.setOnClickListener {
            when {
                tts?.isSpeaking == true -> tts?.stop()
                speechListening -> {
                    speechInput?.stop()
                    speechListening = false
                    binding.statusText.text = "OSIRIS • Готов"
                }
                else -> startSpeechRecognition()
            }
        }

        binding.sendButton.isEnabled = false
        binding.csvButton.isEnabled = false
        binding.voiceButton.isEnabled = false
        binding.statusText.text = "OSIRIS • Загрузка истории..."
        loadChatHistoryAsync()
    }

    private fun loadChatHistoryAsync() {
        try {
            executor.execute {
                val savedMessages = chatHistoryStore.load()
                mainHandler.post {
                    if (_binding == null || closing) return@post
                    if (savedMessages.isEmpty()) {
                        addMessage(
                            "Добро пожаловать, Мистер. Я OSIRIS. Нажмите на статус вверху, чтобы выбрать OSIRIS Neural или резервную Qwen.",
                            false
                        )
                    } else {
                        savedMessages.forEach { message ->
                            addMessage(
                                message.content,
                                message.role == ChatMessage.ROLE_USER,
                                persist = false
                            )
                        }
                    }
                    historyReady = true
                    binding.sendButton.isEnabled = true
                    binding.csvButton.isEnabled = true
                    binding.voiceButton.isEnabled = true
                    binding.statusText.text = if (nativeLoaded) {
                        "OSIRIS • JNI подключён"
                    } else {
                        "OSIRIS • Ошибка JNI"
                    }
                }
            }
        } catch (_: RejectedExecutionException) {
            historyReady = true
            binding.sendButton.isEnabled = true
            binding.csvButton.isEnabled = true
            binding.voiceButton.isEnabled = true
            addMessage("Не удалось запустить загрузку истории чата.", false, persist = false)
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val result = tts?.setLanguage(Locale("ru", "RU"))

            if (result != null &&
                result != TextToSpeech.LANG_MISSING_DATA &&
                result != TextToSpeech.LANG_NOT_SUPPORTED
            ) {
                tts?.setSpeechRate(0.92f)
                tts?.setPitch(0.85f)

                val russianVoice = tts?.voices
                    ?.firstOrNull {
                        it.locale.language == "ru" &&
                            !it.isNetworkConnectionRequired
                    }

                if (russianVoice == null) {
                    ttsReady = false
                    showToast("Не найден установленный офлайн-голос русского языка. Скачайте голосовой пакет в настройках TTS Android.")
                    return
                }

                tts?.voice = russianVoice
                ttsReady = true

                mainHandler.post {
                    if (_binding != null && !closing) {
                        binding.statusText.text =
                            if (modelReady) {
                                "OSIRIS • $activeModelLabel • Голос готов"
                            } else {
                                "OSIRIS • Голос готов"
                            }
                    }
                }
            } else {
                ttsReady = false
                showToast("Русский голос не установлен. Проверьте настройки TTS Android.")
            }
        } else {
            ttsReady = false
            showToast("Не удалось запустить голосовой движок.")
        }
    }

    private fun startSpeechRecognition() {
        if (closing || loading || generating || !historyReady) return

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
            return
        }

        if (tts?.isSpeaking == true) tts?.stop()
        binding.statusText.text = "OSIRIS • Слушаю офлайн..."
        speechListening = speechInput?.start() == true
        if (!speechListening) binding.statusText.text = "OSIRIS • Готов"
    }

    private fun submitMessage(message: String) {
        if (message.isBlank() || closing) return
        if (!historyReady) {
            showToast("История чата ещё загружается. Подождите немного.")
            return
        }

        val chatInput = try {
            AndroidCoreGateway.readChatRequest(
                AndroidCoreGateway.createChatRequest(message)
            )
        } catch (error: CoreProtocol.ProtocolException) {
            addMessage("Не удалось принять сообщение: ${error.message}", false)
            return
        }

        if (GitHubCommandResolver.containsCredential(chatInput.text)) {
            binding.messageInput.text.clear()
            addMessage(
                "Похоже, сообщение содержит токен GitHub. Оно не было сохранено и отправлено. Для подключения используйте /github connect и вставьте токен в защищённое поле.",
                false
            )
            return
        }

        binding.messageInput.text.clear()
        addMessage(chatInput.text, true)

        if (handleMemoryCommand(chatInput.text)) return

        if (handleBackgroundTaskCommand(chatInput.text)) return

        if (handleGitHubCommand(chatInput.text)) return

        if (handleInstalledAppCommand(chatInput.text)) return

        if (handleDeviceAction(chatInput.text)) return

        if (handlePhoneAction(chatInput.text)) return

        if (handleWebSearch(chatInput.text)) return

        if (!modelReady) {
            addMessage("Мистер, сначала загрузите OSIRIS Neural или резервную модель.", false)
            return
        }

        if (generating) {
            addMessage("Мистер, подождите, я ещё формирую ответ.", false)
            return
        }

        generateAnswer(chatInput.text)
    }


    /** Background research uses public read-only APIs and requires explicit confirmation before sending a query. */
    private fun enqueueResearchTask(taskId: String, scheduler: BackgroundTaskScheduler) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            pendingResearchTaskId = taskId
            try {
                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            } catch (_: IllegalStateException) {
                pendingResearchTaskId = null
                scheduler.enqueue(taskId, requiresNetwork = true)
            }
        } else {
            scheduler.enqueue(taskId, requiresNetwork = true)
        }
    }
    /**
     * Task-store JSON I/O and scheduler state transitions are synchronous, so
     * chat task commands are executed away from the main thread. Permission
     * prompts and chat rendering are returned to the UI thread.
     */
    private fun handleBackgroundTaskCommand(message: String): Boolean {
        val command = BackgroundTaskCommandResolver.resolve(message) ?: return false
        val app = application as OsirisApplication
        try {
            taskExecutor.execute {
                if (command is BackgroundTaskCommand.Research) {
                    mainHandler.post {
                        if (_binding == null || closing) return@post
                        AlertDialog.Builder(this)
                            .setTitle("Передать поисковый запрос публичным сервисам?")
                            .setMessage(
                                "Для исследования текст запроса будет отправлен в Bing Web Search, Wikipedia, Crossref и OpenAlex. " +
                                    "OSIRIS также загрузит до двух найденных веб-страниц по HTTPS. Эти сайты получат " +
                                    "сетевые запросы и технические данные соединения, например IP-адрес. Не включайте " +
                                    "пароли, токены, личные или конфиденциальные данные. OSIRIS выполнит только чтение " +
                                    "и не будет входить в аккаунты или изменять внешние данные."
                            )
                            .setNegativeButton("Отмена", null)
                            .setPositiveButton("Продолжить") { _, _ ->
                                createResearchTask(command.query, app)
                            }
                            .show()
                    }
                    return@execute
                }

                val response = runCatching {
                    val store = app.taskStore
                    val scheduler = BackgroundTaskScheduler(app)
                    when (command) {
                        BackgroundTaskCommand.ListTasks -> {
                            val tasks = store.list()
                            if (tasks.isEmpty()) {
                                "Список фоновых задач пуст. Для запуска исследования: «исследуй: тема»."
                            } else {
                                val report = tasks.take(20).joinToString("\n\n") { task ->
                                    val output = task.output.takeIf { it.isNotBlank() }
                                        ?.let { "\nРезультат: ${it.take(900)}" }.orEmpty()
                                    "${task.id.take(8)} • ${taskStatusLabel(task.status)} • ${task.progress}%\n" +
                                        "${task.title}\nЭтап: ${task.currentStep.ifBlank { "ожидает выполнения" }}$output"
                                }
                                "Фоновые задачи (последние 20):\n\n$report"
                            }
                        }
                        is BackgroundTaskCommand.Details -> {
                            val matches = store.list().filter {
                                it.id.startsWith(command.idPrefix, ignoreCase = true)
                            }
                            when (matches.size) {
                                0 -> "Задача с таким ID не найдена."
                                1 -> {
                                    val task = matches.single()
                                    val updated = java.text.DateFormat.getDateTimeInstance()
                                        .format(java.util.Date(task.updatedAtMillis))
                                    buildString {
                                        append("Задача ${task.id}\n")
                                        append("Название: ${task.title}\n")
                                        append("Статус: ${taskStatusLabel(task.status)} • ${task.progress}%\n")
                                        append("Цель: ${task.goal}\n")
                                        append("Разрешения: ${task.permissionScope}\n")
                                        append("Этап: ${task.currentStep.ifBlank { "не указан" }}\n")
                                        append("Повторные попытки: ${task.retryCount}\n")
                                        append("Обновлена: $updated\n\n")
                                        append("Полный результат:\n")
                                        append(task.output.ifBlank { "Результат пока не сохранён." })
                                    }
                                }
                                else -> "Префикс ID неоднозначен. Укажите больше символов."
                            }
                        }
                        is BackgroundTaskCommand.Pause,
                        is BackgroundTaskCommand.Resume,
                        is BackgroundTaskCommand.Cancel,
                        is BackgroundTaskCommand.Delete -> {
                            val idPrefix = when (command) {
                                is BackgroundTaskCommand.Pause -> command.idPrefix
                                is BackgroundTaskCommand.Resume -> command.idPrefix
                                is BackgroundTaskCommand.Cancel -> command.idPrefix
                                is BackgroundTaskCommand.Delete -> command.idPrefix
                                else -> error("Unsupported task command.")
                            }
                            val matches = store.list().filter {
                                it.id.startsWith(idPrefix, ignoreCase = true)
                            }
                            if (matches.size != 1) {
                                if (matches.isEmpty()) "Задача с таким ID не найдена."
                                else "Префикс ID неоднозначен. Укажите больше символов."
                            } else {
                                val task = matches.single()
                                when (command) {
                                    is BackgroundTaskCommand.Pause -> scheduler.pause(task.id)
                                    is BackgroundTaskCommand.Resume -> scheduler.resume(task.id, requiresNetwork = true)
                                    is BackgroundTaskCommand.Cancel -> scheduler.cancel(task.id)
                                    is BackgroundTaskCommand.Delete -> {
                                        check(store.deleteTerminal(task.id)) {
                                            "Удалять можно только завершённые, отменённые или завершившиеся ошибкой задачи."
                                        }
                                    }
                                    else -> Unit
                                }
                                val updated = if (command is BackgroundTaskCommand.Delete) null else store.get(task.id)
                                if (command is BackgroundTaskCommand.Delete) {
                                    "Задача ${task.id.take(8)} удалена."
                                } else {
                                    "Задача ${task.id.take(8)}: ${updated?.let { taskStatusLabel(it.status) } ?: "состояние неизвестно"}."
                                }
                            }
                        }
                        BackgroundTaskCommand.Help -> {
                            "Команды OSIRIS:\n" +
                                "• исследуй: тема — запустить исследование в русской Wikipedia\n" +
                                "• задачи — список фоновых задач\n" +
                                "• покажи задачу ID — полный результат и параметры задачи\n" +
                                "• пауза задача ID / продолжи задача ID\n" +
                                "• отмени задачу ID / удали задачу ID (только завершённую)\n" +
                                "• память / запомни: факт / забудь: факт\n" +
                                "• анализ CSV — кнопка файла рядом с полем ввода\n" +
                                "• голосовой ввод — кнопка микрофона\n" +
                                "• /github connect — защищённо подключить токен; /github status; /github disconnect\n" +
                                "• /github repos — список репозиториев\n" +
                                "• /github tree owner/repo [ветка] — дерево файлов\n" +
                                "• /github file owner/repo/путь — чтение файла\n\n" +
                                "Фоновый поиск и исследование используют публичные API Bing Web Search, Wikipedia, Crossref и OpenAlex, а также загружают не более двух найденных HTTPS-страниц; перед отправкой запроса OSIRIS показывает подтверждение. Автономное изменение кода и запись в GitHub пока не подключены."
                        }
                        is BackgroundTaskCommand.Research -> error("Research command should be handled separately.")
                    }
                }.getOrElse { error ->
                    "Не удалось выполнить команду задачи: ${error.message ?: "неизвестная ошибка"}"
                }

                mainHandler.post {
                    if (_binding != null && !closing) addMessage(response, false)
                }
            }
        } catch (_: RejectedExecutionException) {
            addMessage("OSIRIS закрывается и больше не принимает команды задач.", false)
        }
        return true
    }


    /** Create and schedule research only after the user approves external query sharing. */
    private fun createResearchTask(query: String, app: OsirisApplication) {
        try {
            taskExecutor.execute {
                val created = runCatching {
                    app.taskStore.create(
                        title = "Исследование: ${query.take(120)}",
                        goal = query,
                        permissionScope = "Только чтение публичных API Bing Web Search, Wikipedia, Crossref и OpenAlex, а также не более двух общедоступных HTTPS-страниц из результатов Bing. Сервисы получают текст запроса, а сайты — запросы загрузки и технические данные соединения; без входа в аккаунты и изменения внешних данных."
                    )
                }
                mainHandler.post {
                    if (_binding == null || closing) return@post
                    created.onSuccess { task ->
                        enqueueResearchTask(task.id, BackgroundTaskScheduler(app))
                        addMessage(
                            "Исследование поставлено в фоновую очередь. ID: ${task.id.take(8)}. Проверить состояние: «задачи». Результаты будут сохранены в карточке задачи.",
                            false
                        )
                    }.onFailure { error ->
                        addMessage("Не удалось создать исследование: ${error.message ?: "неизвестная ошибка"}", false)
                    }
                }
            }
        } catch (_: RejectedExecutionException) {
            addMessage("OSIRIS закрывается и больше не принимает команды задач.", false)
        }
    }

    /** GitHub access is opt-in and read-only; credential input is never added to chat history. */
    private fun handleGitHubCommand(message: String): Boolean {
        val command = GitHubCommandResolver.resolve(message) ?: return false
        when (command) {
            GitHubCommand.Status -> runGitHubRead("статус подключения") {
                if (githubTokenStore.read() != null) {
                    "GitHub: проверенный токен сохранён на этом устройстве. Доступ только для чтения."
                } else {
                    "GitHub: не подключён. Общедоступные репозитории можно читать командами /github tree owner/repo и /github file owner/repo/путь без токена. Для /github repos и доступа к личным репозиториям подключите токен с минимальными read-only разрешениями."
                }
            }
            GitHubCommand.Connect -> showGitHubTokenDialog()
            GitHubCommand.Disconnect -> runGitHubRead("отключение") {
                githubTokenStore.clear()
                "Токен GitHub удалён с устройства."
            }
            GitHubCommand.Repositories -> runGitHubRead("список репозиториев") {
                val repos = githubClient().listRepositories()
                if (repos.isEmpty()) "GitHub не вернул репозитории."
                else repos.take(50).joinToString("\n") { repo ->
                    "${repo.fullName} • ${if (repo.private) "private" else "public"} • ветка: ${repo.defaultBranch}"
                } + if (repos.size > 50) "\nПоказаны первые 50 репозиториев." else ""
            }
            is GitHubCommand.Tree -> runGitHubRead("дерево ${command.owner}/${command.repo}") {
                val entries = githubClient().listTree(command.owner, command.repo, command.branch)
                if (entries.isEmpty()) "Репозиторий пуст или дерево недоступно."
                else entries.take(100).joinToString("\n") { entry ->
                    "${if (entry.type == "tree") "📁" else "📄"} ${entry.path}" +
                        if (entry.type == "blob") " (${entry.size} Б)" else ""
                } + if (entries.size > 100) "\nПоказаны первые 100 из ${entries.size} записей." else ""
            }
            is GitHubCommand.File -> runGitHubRead("файл ${command.owner}/${command.repo}/${command.path}") {
                val file = githubClient().readFile(command.owner, command.repo, command.path)
                val display = file.content.take(16_000)
                "Файл: ${file.path} • ${file.size} Б\n\n${display}" +
                    if (file.content.length > display.length) "\n\n[Показана первая часть файла.]" else ""
            }
        }
        return true
    }

    private fun githubClient(): GitHubApiClient = GitHubApiClient(
        transport = UrlConnectionGitHubTransport(),
        tokenProvider = { githubTokenStore.read() }
    )

    private fun showGitHubTokenDialog() {
        val input = EditText(this).apply {
            hint = "ghp_… или github_pat_…"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine(true)
            setPadding(dp(20), dp(12), dp(20), dp(12))
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Подключить GitHub")
            .setMessage(
                "Вставьте Personal Access Token. Для чтения репозиториев достаточно минимальных read-only разрешений. " +
                    "Не выдавайте Contents: write, Administration или workflow write. Токен не попадёт в историю чата."
            )
            .setView(input)
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Проверить и сохранить", null)
            .create()
        dialog.setOnShowListener {
            val confirm = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            confirm.setOnClickListener {
                val token = input.text.toString().trim()
                if (token.length !in 20..512 || token.any(Char::isWhitespace)) {
                    input.error = "Ожидается токен длиной 20–512 символов без пробелов."
                    return@setOnClickListener
                }
                input.isEnabled = false
                confirm.isEnabled = false
                dialog.setCancelable(false)
                dialog.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled = false
                confirm.text = "Проверка и сохранение…"
                executor.execute {
                    val connection = runCatching {
                        val username = GitHubApiClient(
                            transport = UrlConnectionGitHubTransport(),
                            tokenProvider = { token }
                        ).verifyToken(token)
                        check(!closing) { "Подключение отменено при закрытии OSIRIS." }
                        githubTokenStore.save(token)
                        username
                    }
                    mainHandler.post {
                        if (_binding == null || closing || !dialog.isShowing) return@post
                        if (connection.isSuccess) {
                            input.text?.clear()
                            dialog.dismiss()
                            addMessage(
                                "GitHub подключён как @${connection.getOrThrow()}. Токен зашифрован Android Keystore и хранится только на этом устройстве.",
                                false
                            )
                        } else {
                            input.isEnabled = true
                            confirm.isEnabled = true
                            dialog.setCancelable(true)
                            dialog.getButton(AlertDialog.BUTTON_NEGATIVE).isEnabled = true
                            confirm.text = "Проверить и сохранить"
                            input.error = connection.exceptionOrNull()?.message ?: "Не удалось проверить или сохранить токен GitHub."
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    private fun runGitHubRead(label: String, operation: () -> String) {
        if (closing) return
        binding.statusText.text = "OSIRIS • GitHub: $label..."
        executor.execute {
            val result = try {
                operation()
            } catch (error: Exception) {
                "Ошибка GitHub: ${error.message ?: "неизвестная ошибка"}"
            } catch (error: LinkageError) {
                "Ошибка сетевого компонента GitHub: ${error.message ?: "неизвестная ошибка"}"
            }
            mainHandler.post {
                if (_binding != null && !closing) {
                    binding.statusText.text = "OSIRIS • Готов"
                    addMessage(result, false)
                }
            }
        }
    }

    private fun taskStatusLabel(status: BackgroundTaskStore.Status): String = when (status) {
        BackgroundTaskStore.Status.QUEUED -> "в очереди"
        BackgroundTaskStore.Status.RUNNING -> "выполняется"
        BackgroundTaskStore.Status.PAUSED -> "приостановлена"
        BackgroundTaskStore.Status.CANCELLED -> "отменена"
        BackgroundTaskStore.Status.COMPLETED -> "завершена"
        BackgroundTaskStore.Status.FAILED -> "ошибка"
    }

    /**
     * Memory is deliberately explicit: arbitrary chat text is never saved as a fact.
     * Supported commands: "запомни: ...", "забудь: ...", "память",
     * "/remember ...", "/forget ...", "/memory", and "/forget-all".
     */
    /**
     * MemoryManager uses synchronous SharedPreferences/JSON operations. Keep
     * those reads and writes on the task I/O executor, and render results only
     * while this Activity is still alive.
     */
    private fun handleMemoryCommand(message: String): Boolean {
        val normalized = message.trim()
        val lower = normalized.lowercase(Locale.ROOT)

        if (lower == "память" || lower == "/memory") {
            executeMemoryOperation {
                val facts = memoryStore.load()
                if (facts.isEmpty()) {
                    "Долговременная память пока пуста. Чтобы добавить факт, напишите: запомни: ..."
                } else {
                    "Сохранённые факты:\n" + facts.mapIndexed { index, fact ->
                        "${index + 1}. ${fact.text}"
                    }.joinToString("\n")
                }
            }
            return true
        }

        if (lower == "/forget-all") {
            AlertDialog.Builder(this)
                .setTitle("Очистить долговременную память?")
                .setMessage("Все сохранённые факты OSIRIS будут удалены. Это действие нельзя отменить.")
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Очистить") { _, _ ->
                    executeMemoryOperation {
                        memoryStore.clear()
                        "Все сохранённые факты удалены, Мистер."
                    }
                }
                .show()
            return true
        }

        val rememberValue = when {
            lower.startsWith("запомни:") -> normalized.substringAfter(':').trim()
            lower == "/remember" -> ""
            lower.startsWith("/remember ") -> normalized.substringAfter(' ').trim()
            else -> null
        }
        if (rememberValue != null) {
            executeMemoryOperation {
                when (memoryStore.remember(rememberValue)) {
                    MemoryManager.RememberResult.SAVED ->
                        "Запомнил и сохранил локально, Мистер."
                    MemoryManager.RememberResult.UPDATED ->
                        "Обновил этот факт в долговременной памяти."
                    MemoryManager.RememberResult.INVALID ->
                        "Не вижу текста факта. Пример: запомни: предпочитаю краткие ответы."
                    MemoryManager.RememberResult.TOO_LONG ->
                        "Факт слишком длинный. Ограничение — 500 символов."
                    MemoryManager.RememberResult.SENSITIVE ->
                        "Не сохраняю пароли, ключи, токены и платёжные данные."
                }
            }
            return true
        }

        val forgetValue = when {
            lower.startsWith("забудь:") -> normalized.substringAfter(':').trim()
            lower == "/forget" -> ""
            lower.startsWith("/forget ") -> normalized.substringAfter(' ').trim()
            else -> null
        }
        if (forgetValue != null) {
            executeMemoryOperation {
                if (memoryStore.forget(forgetValue)) {
                    "Удалил совпадающий факт из памяти."
                } else {
                    "Не нашёл такой факт в долговременной памяти."
                }
            }
            return true
        }

        return false
    }

    private fun executeMemoryOperation(operation: () -> String) {
        try {
            taskExecutor.execute {
                val result = runCatching(operation)
                mainHandler.post {
                    if (_binding != null && !closing) {
                        addMessage(
                            result.getOrElse { error ->
                                "Не удалось выполнить операцию с памятью: ${error.message ?: "ошибка хранилища"}"
                            },
                            false
                        )
                    }
                }
            }
        } catch (_: RejectedExecutionException) {
            addMessage("OSIRIS закрывается и больше не принимает команды памяти.", false)
        }
    }

    /** Opens only an installed launcher activity selected by its visible app label. */
    private fun handleInstalledAppCommand(message: String): Boolean {
        val requestedName = AppLaunchCommandResolver.resolve(message) ?: return false
        val matches = try {
            InstalledAppResolver.find(this, requestedName)
        } catch (error: Exception) {
            addMessage("Не удалось получить список приложений: ${error.message}", false)
            return true
        }

        when (matches.size) {
            0 -> addMessage("Не нашёл установленное приложение «$requestedName».", false)
            1 -> confirmAndLaunch(matches.single())
            else -> AlertDialog.Builder(this)
                .setTitle("Какое приложение открыть?")
                .setItems(matches.map { it.label }.toTypedArray()) { _, index ->
                    matches.getOrNull(index)?.let(::confirmAndLaunch)
                }
                .setNegativeButton("Отмена", null)
                .show()
        }
        return true
    }

    private fun confirmAndLaunch(app: LaunchableApp) {
        AlertDialog.Builder(this)
            .setTitle("Запустить приложение?")
            .setMessage("OSIRIS откроет «${app.label}».")
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Запустить") { _, _ ->
                try {
                    startActivity(app.createIntent())
                } catch (_: ActivityNotFoundException) {
                    addMessage("Приложение «${app.label}» больше недоступно.", false)
                } catch (error: SecurityException) {
                    addMessage("Android запретил запуск приложения: ${error.message}", false)
                }
            }
            .show()
    }

    /**
     * Device actions are deliberately allowlisted and always require a user
     * confirmation. OSIRIS opens Android settings screens; it never toggles
     * protected system state or invokes arbitrary intents from chat text.
     */
    private fun handleDeviceAction(message: String): Boolean {
        val action = DeviceActionResolver.resolve(message) ?: return false
        AlertDialog.Builder(this)
            .setTitle("Открыть настройки телефона?")
            .setMessage("OSIRIS откроет раздел «${action.displayName}». Изменения вы выполните самостоятельно.")
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Открыть") { _, _ ->
                val intent = Intent(action.settingsAction)
                try {
                    startActivity(intent)
                } catch (_: ActivityNotFoundException) {
                    try {
                        startActivity(Intent(Settings.ACTION_SETTINGS))
                    } catch (error: Exception) {
                        addMessage("Не удалось открыть настройки Android: ${error.message}", false)
                    }
                } catch (error: Exception) {
                    addMessage("Не удалось открыть настройки Android: ${error.message}", false)
                }
            }
            .show()
        return true
    }



    /** Opens the dialer or SMS composer; Android always leaves the final action to the user. */
    private fun handlePhoneAction(message: String): Boolean {
        return when (val action = PhoneActionResolver.resolve(message)) {
            null -> false
            is PhoneAction.Dial -> {
                AlertDialog.Builder(this)
                    .setTitle("Открыть набор номера?")
                    .setMessage("Будет открыт номер ${action.number}. Вызов начнётся только после вашего нажатия в приложении телефона.")
                    .setNegativeButton("Отмена", null)
                    .setPositiveButton("Открыть") { _, _ ->
                        try {
                            startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", action.number, null)))
                        } catch (error: Exception) {
                            addMessage("Не удалось открыть набор номера: ${error.message}", false)
                        }
                    }
                    .show()
                true
            }
            is PhoneAction.Sms -> {
                AlertDialog.Builder(this)
                    .setTitle("Открыть новое SMS?")
                    .setMessage("Будет подготовлено сообщение для ${action.number}. Отправку вы подтвердите самостоятельно.")
                    .setNegativeButton("Отмена", null)
                    .setPositiveButton("Продолжить") { _, _ ->
                        try {
                            val intent = Intent(
                                Intent.ACTION_SENDTO,
                                Uri.fromParts("smsto", action.number, null)
                            ).putExtra("sms_body", action.message)
                            startActivity(intent)
                        } catch (error: Exception) {
                            addMessage("Не удалось открыть SMS: ${error.message}", false)
                        }
                    }
                    .show()
                true
            }
        }
    }

    /**
     * Hands an explicitly requested web search to the user's browser/search app.
     * OSIRIS does not claim to have read or verified the resulting pages.
     */
    private fun handleWebSearch(message: String): Boolean {
        val query = WebSearchCommandResolver.resolve(message) ?: return false
        AlertDialog.Builder(this)
            .setTitle("Передать запрос публичным поисковым сервисам?")
            .setMessage(
                "Запрос «$query» будет отправлен в Bing Web Search, Wikipedia, Crossref и OpenAlex. " +
                    "OSIRIS также загрузит до двух найденных HTTPS-страниц; сайты получат сетевые " +
                    "запросы и технические данные соединения, например IP-адрес. Не включайте пароли, " +
                    "токены, личные или конфиденциальные данные. OSIRIS выполнит только чтение; " +
                    "результаты и ссылки сохранятся в фоновой задаче."
            )
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Искать") { _, _ ->
                createResearchTask(query, application as OsirisApplication)
            }
            .show()
        return true
    }
    private fun speak(text: String) {
        if (!ttsReady || closing || text.isBlank()) return

        tts?.speak(
            text,
            TextToSpeech.QUEUE_FLUSH,
            null,
            "OSIRIS_SPEECH"
        )
    }

    private fun showToast(message: String) {
        mainHandler.post {
            if (!closing) {
                Toast.makeText(
                    this,
                    message,
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    private fun openModelPicker() {
        if (!nativeLoaded) {
            addMessage("Нативная библиотека OSIRIS не загружена.", false)
            return
        }

        if (loading || closing || generating) return

        modelPicker.launch(arrayOf("*/*"))
    }

    private fun copyAndLoadModel(uri: Uri) {
        if (loading || closing) return

        loading = true
        binding.statusText.text = "OSIRIS • Копирую модель..."

        executor.execute {
            var result: String

            try {
                val sourceName = getDocumentDisplayName(uri)
                val modelDescriptor = ModelCatalog.fromSourceName(sourceName)
                val modelFile = File(filesDir, modelDescriptor.fileName)
                val temporaryFile = File(filesDir, "${modelDescriptor.fileName}.tmp")
                val backupFile = File(filesDir, "${modelDescriptor.fileName}.bak")
                val previousModelLabel = activeModelLabel

                mainHandler.post {
                    if (_binding != null && !closing) {
                        binding.statusText.text = "OSIRIS • Проверяю ${modelDescriptor.displayName}..."
                    }
                }

                val input = contentResolver.openInputStream(uri)
                    ?: throw IllegalStateException("Не удалось открыть файл.")

                val installResult = ModelFileInstaller.installAndLoad(
                    source = input,
                    target = modelFile,
                    temporary = temporaryFile,
                    backup = backupFile,
                    minimumFileSizeBytes = modelDescriptor.minimumFileSizeBytes,
                    unloadCurrent = modelRuntime::unload,
                    loadModel = modelRuntime::load
                )

                modelReady = installResult.candidateLoaded || installResult.previousModelRestored
                if (installResult.candidateLoaded) {
                    activeModelLabel = modelDescriptor.displayName
                    result = "${modelDescriptor.displayName} успешно загружена. OSIRIS готов к работе, Мистер."
                } else if (installResult.previousModelRestored) {
                    activeModelLabel = previousModelLabel
                    result = "Новая модель не загрузилась. Предыдущая рабочая модель восстановлена и активна."
                } else {
                    modelReady = false
                    activeModelLabel = "Модель не выбрана"
                    result = "Не удалось загрузить модель: ${installResult.failureMessage ?: "неизвестная ошибка"}"
                }
            } catch (error: Exception) {
                result = "Ошибка загрузки: ${error.message}"
            } catch (error: UnsatisfiedLinkError) {
                result = "Ошибка JNI: ${error.message}"
            }

            loading = false

            mainHandler.post {
                if (_binding != null && !closing) {
                    binding.statusText.text = if (modelReady) {
                        "OSIRIS • $activeModelLabel"
                    } else {
                        "OSIRIS • Ожидаю модель"
                    }

                    addMessage(result, false)
                }
            }
        }
    }

    private fun getDocumentDisplayName(uri: Uri): String {
        val displayName = runCatching {
            contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (column >= 0) cursor.getString(column) else null
                } else {
                    null
                }
            }
        }.getOrNull()

        return displayName?.takeIf { it.isNotBlank() }
            ?: Uri.decode(uri.lastPathSegment.orEmpty())
    }

    private fun analyzeCsv(uri: Uri) {
        if (closing || loading || generating) return
        binding.statusText.text = "OSIRIS • Анализирую CSV..."
        binding.csvButton.isEnabled = false

        executor.execute {
            val result = try {
                val bytes = ByteArrayOutputStream()
                contentResolver.openInputStream(uri)?.use { input ->
                    val buffer = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > CsvAnalyzer.MAX_INPUT_CHARS) {
                            throw IllegalArgumentException("CSV превышает лимит 512 КиБ.")
                        }
                        bytes.write(buffer, 0, count)
                    }
                } ?: throw IllegalStateException("Не удалось открыть выбранный файл.")

                val csvText = bytes.toByteArray().toString(Charsets.UTF_8)
                val displayName = uri.lastPathSegment?.substringAfterLast('/') ?: "selected.csv"
                val request = AndroidCoreGateway.createCsvAnalysisRequest(displayName, csvText)
                val response = CoreProtocol.validateResponse(coreDispatcher.dispatch(request))
                if (response.getString("status") == "error") {
                    throw IllegalStateException(response.getJSONObject("error").getString("message"))
                }
                response.getJSONObject("result").getString("report")
            } catch (error: Exception) {
                "Не удалось проанализировать CSV: ${error.message ?: "неизвестная ошибка"}"
            } catch (error: OutOfMemoryError) {
                "Недостаточно памяти для анализа CSV. Выберите файл меньшего размера."
            }

            mainHandler.post {
                if (_binding != null && !closing) {
                    binding.csvButton.isEnabled = true
                    binding.statusText.text = "OSIRIS • Готов"
                    addMessage(result, false)
                }
            }
        }
    }

    private fun generateAnswer(message: String) {
        if (closing || !modelReady || generating) return

        generating = true
        binding.statusText.text = "OSIRIS • Думаю..."
        binding.sendButton.isEnabled = false
        binding.voiceButton.isEnabled = false

        executor.execute {
            val answer = try {
                val request = AndroidCoreGateway.createChatRequest(message)
                val response = CoreProtocol.validateResponse(coreDispatcher.dispatch(request))
                if (response.getString("status") == "error") {
                    throw IllegalStateException(response.getJSONObject("error").getString("message"))
                }
                response.getJSONObject("result").getString("text")
            } catch (error: Exception) {
                "Ошибка генерации: ${error.message}"
            } catch (error: UnsatisfiedLinkError) {
                "Ошибка JNI: ${error.message}"
            }

            mainHandler.post {
                generating = false

                if (_binding != null && !closing) {
                    addMessage(answer, false)
                    speak(answer)

                    binding.statusText.text = "OSIRIS • Готов"
                    binding.sendButton.isEnabled = true
                    binding.voiceButton.isEnabled = true
                }
            }
        }
    }

    private fun textLinksExist(view: TextView): Boolean =
        (view.text as? android.text.Spannable)?.getSpans(
            0, view.text.length, android.text.style.URLSpan::class.java
        )?.isNotEmpty() == true

    private fun addMessage(
        message: String,
        fromUser: Boolean,
        persist: Boolean = true
    ) {
        val currentBinding = _binding ?: return

        if (persist && message.isNotBlank()) {
            val entry = ChatMessage(
                role = if (fromUser) ChatMessage.ROLE_USER else ChatMessage.ROLE_ASSISTANT,
                content = message,
                createdAt = System.currentTimeMillis()
            )
            // Queue history serialization on the same ordered executor as model
            // work: the user's turn is persisted before its response reads context.
            try {
                executor.execute { chatHistoryStore.append(entry) }
            } catch (_: RejectedExecutionException) {
                if (!closing) {
                    showToast("История чата не сохранена: фоновая очередь недоступна.")
                }
            }
        }

        val textView = TextView(this).apply {
            text = message
            textSize = 16f
            setTextColor(Color.WHITE)
            if (!fromUser) {
                // Make HTTPS/HTTP references in assistant research output tappable.
                // WEB_URLS deliberately avoids auto-linking arbitrary URI schemes.
                Linkify.addLinks(this, Linkify.WEB_URLS)
                if (textLinksExist(this)) {
                    movementMethod = LinkMovementMethod.getInstance()
                    setLinkTextColor(Color.rgb(130, 190, 255))
                }
            }
            setPadding(dp(14), dp(10), dp(14), dp(10))

            background = GradientDrawable().apply {
                setColor(
                    if (fromUser) {
                        Color.rgb(35, 75, 110)
                    } else {
                        Color.rgb(45, 45, 50)
                    }
                )
                cornerRadius = dp(16).toFloat()
            }

            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = if (fromUser) Gravity.END else Gravity.START
                bottomMargin = dp(8)
            }
        }

        currentBinding.chatContainer.addView(textView)

        currentBinding.chatScroll.post {
            currentBinding.chatScroll.fullScroll(View.FOCUS_DOWN)
        }
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }

    companion object {
    }

    override fun onDestroy() {
        closing = true

        speechInput?.destroy()
        speechInput = null
        speechListening = false

        tts?.stop()
        tts?.shutdown()
        tts = null
        ttsReady = false

        if (nativeLoaded) {
            executor.execute {
                try {
                    modelRuntime.unload()
                } catch (_: Throwable) {
                }
            }
        }

        executor.shutdown()
        taskExecutor.shutdown()
        _binding = null

        super.onDestroy()
    }
}
