package com.koski.watchnote

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface

class MainActivity : Activity() {

    private lateinit var textInput: EditText
    private lateinit var limitInput: EditText
    private lateinit var pauseInput: EditText
    private lateinit var statusView: TextView
    private lateinit var sendButton: Button
    private lateinit var stopButton: Button
    private lateinit var serverButton: Button
    private lateinit var serverView: TextView
    private lateinit var updateButton: Button

    private val scope = MainScope()
    private val pending = ArrayDeque<String>()
    private var sendJob: Job? = null
    private var server: PcServer? = null
    private var nextNotificationId = 100_000
    private var newRelease: Updater.Release? = null
    private var downloadedApk: File? = null
    private val sender by lazy { Sender(this) }
    private val updater by lazy { Updater(this) }
    private val prefs by lazy { getSharedPreferences("settings", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        sender.ensureChannel()
        askForNotificationPermission()
        buildUi()
        handleShare(intent)
        checkForUpdate(silent = true)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleShare(intent)
    }

    override fun onDestroy() {
        server?.stop()
        scope.cancel()
        super.onDestroy()
    }

    private fun askForNotificationPermission() {
        val permission = Manifest.permission.POST_NOTIFICATIONS
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(permission), 1)
        }
    }

    private fun buildUi() {
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(16), dp(16), dp(16), dp(16))

        root.addView(titleRow())
        root.addView(settingsCard(), below())

        textInput = editText("Вставьте или напишите текст")
        textInput.gravity = Gravity.TOP or Gravity.START
        textInput.minLines = 6
        root.addView(textInput, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply {
            topMargin = dp(12)
        })

        sendButton = primaryButton("Отправить на часы")
        stopButton = secondaryButton("Стоп")
        stopButton.isEnabled = false
        val actions = LinearLayout(this)
        actions.orientation = LinearLayout.HORIZONTAL
        actions.addView(sendButton, weighted(1f, dp(8)))
        actions.addView(stopButton, weighted(1f, 0))
        root.addView(actions, below())

        val rulerButton = secondaryButton("Тест лимита")
        rulerButton.setOnClickListener { textInput.setText(TEST_RULER) }
        root.addView(rulerButton, below())

        val clearButton = secondaryButton("Убрать все уведомления с телефона")
        clearButton.setOnClickListener {
            sender.clearAll()
            toast("Убрано")
        }
        root.addView(clearButton, below())

        serverButton = secondaryButton("Сервер для ПК: выкл")
        root.addView(serverButton, below())
        serverView = TextView(this)
        serverView.setTextColor(getColor(R.color.text_secondary))
        root.addView(serverView)

        statusView = TextView(this)
        statusView.setTextColor(getColor(R.color.text_secondary))
        root.addView(statusView, below())

        val versionView = TextView(this)
        versionView.text = "Сборка ${BuildConfig.VERSION_CODE}"
        versionView.setTextColor(getColor(R.color.text_secondary))
        updateButton = secondaryButton("Проверить обновления")
        val footer = LinearLayout(this)
        footer.orientation = LinearLayout.HORIZONTAL
        footer.gravity = Gravity.CENTER_VERTICAL
        footer.addView(versionView, weighted(1f, dp(8)))
        footer.addView(updateButton)
        root.addView(footer, below())

        setContentView(root)

        sendButton.setOnClickListener { sendFromDraft() }
        stopButton.setOnClickListener { stopSending() }
        serverButton.setOnClickListener { toggleServer() }
        updateButton.setOnClickListener { onUpdateClicked() }
    }

    private fun titleRow(): View {
        val icon = ImageView(this)
        icon.setImageResource(R.mipmap.ic_launcher)
        icon.layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(12) }

        val title = TextView(this)
        title.text = "На часы"
        title.setTextAppearance(android.R.attr.textAppearanceLarge)
        title.typeface = Typeface.DEFAULT_BOLD

        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.addView(icon)
        row.addView(title)
        return row
    }

    private fun settingsCard(): View {
        val caption = TextView(this)
        caption.text = "Символов в части (максимум 180)  /  пауза между частями (сек)"
        caption.setTextColor(getColor(R.color.text_secondary))
        caption.textSize = 13f

        limitInput = numberField(prefs.getString("limit", null) ?: DEFAULT_LIMIT)
        pauseInput = numberField(prefs.getString("pause", null) ?: DEFAULT_PAUSE)
        val fields = LinearLayout(this)
        fields.orientation = LinearLayout.HORIZONTAL
        fields.addView(limitInput, weighted(1f, dp(8)))
        fields.addView(pauseInput, weighted(1f, 0))

        val card = LinearLayout(this)
        card.orientation = LinearLayout.VERTICAL
        card.setBackgroundResource(R.drawable.bg_card)
        card.setPadding(dp(14), dp(14), dp(14), dp(14))
        card.addView(caption)
        card.addView(fields, below(dp(8)))
        return card
    }

    private fun editText(hintText: String): EditText {
        val field = EditText(this)
        field.hint = hintText
        field.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        field.setBackgroundResource(R.drawable.bg_field)
        field.setTextColor(getColor(R.color.text_primary))
        field.setHintTextColor(getColor(R.color.text_secondary))
        return field
    }

    private fun numberField(value: String): EditText {
        val field = editText("")
        field.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        field.setText(value)
        return field
    }

    private fun primaryButton(label: String): Button {
        val button = baseButton(label)
        button.setBackgroundResource(R.drawable.bg_button_primary)
        button.backgroundTintList = null
        button.setTextColor(getColor(android.R.color.white))
        return button
    }

    private fun secondaryButton(label: String): Button {
        val button = baseButton(label)
        button.setBackgroundResource(R.drawable.bg_button_secondary)
        button.backgroundTintList = null
        button.setTextColor(getColor(R.color.text_primary))
        return button
    }

    private fun baseButton(label: String): Button {
        val button = Button(this)
        button.text = label
        button.isAllCaps = false
        button.textSize = 16f
        button.minHeight = dp(48)
        button.minimumHeight = dp(48)
        button.setPadding(dp(14), 0, dp(14), 0)
        button.stateListAnimator = null
        return button
    }

    private fun weighted(width: Float, endMargin: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, width)
            .apply { marginEnd = endMargin }

    private fun below(topMargin: Int = dp(12)): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { this.topMargin = topMargin }

    private fun handleShare(intent: Intent) {
        val shared = intent.getStringExtra(Intent.EXTRA_TEXT)
        if (intent.action == Intent.ACTION_SEND && !shared.isNullOrBlank()) textInput.setText(shared)
    }

    private fun sendFromDraft() {
        val text = textInput.text.toString()
        if (enqueue(text)) {
            textInput.text.clear()
            prefs.edit()
                .putString("limit", limitInput.text.toString())
                .putString("pause", pauseInput.text.toString())
                .apply()
        }
    }

    private fun enqueue(text: String): Boolean {
        if (text.isBlank()) {
            toast("Текст пустой")
            return false
        }
        if (!sender.canNotify()) {
            toast("Уведомления запрещены — разрешите их для приложения")
            return false
        }
        pending.addLast(text)
        statusView.text = "В очереди: ${pending.size}"
        pump()
        return true
    }

    private fun pump() {
        if (sendJob?.isActive == true) return
        sendJob = scope.launch {
            while (true) {
                val text = pending.removeFirstOrNull() ?: break
                sendText(text)
            }
        }
    }

    private suspend fun sendText(text: String) {
        // The watch cuts a notification at 180 characters, so a part is never allowed above that.
        val limit = limitInput.number(DEFAULT_LIMIT.toFloat()).toInt().coerceIn(8, WATCH_LIMIT)
        val pauseMs = (pauseInput.number(DEFAULT_PAUSE.toFloat()).coerceIn(0f, 120f) * 1000).toLong()
        val chunks = Chunker.split(text, limit)
        sendButton.isEnabled = false
        stopButton.isEnabled = true
        try {
            for ((index, chunk) in chunks.withIndex()) {
                if (index > 0) delay(pauseMs)
                val title = if (chunks.size == 1) "На часы" else "[${index + 1}/${chunks.size}]"
                sender.post(nextNotificationId++, title, chunk)
                statusView.text = "Отправлено ${index + 1} из ${chunks.size}"
            }
            statusView.text = "Готово: частей — ${chunks.size}"
        } finally {
            sendButton.isEnabled = true
            stopButton.isEnabled = false
        }
    }

    private fun stopSending() {
        sendJob?.cancel()
        pending.clear()
        statusView.text = "Остановлено"
    }

    private fun toggleServer() {
        val running = server
        if (running != null) {
            running.stop()
            server = null
            serverButton.text = "Сервер для ПК: выкл"
            serverView.text = ""
            return
        }
        val created = PcServer { text -> runOnUiThread { enqueue(text) } }
        val port = runCatching { created.start(scope) }.getOrNull()
        if (port == null) {
            toast("Не удалось запустить сервер")
            return
        }
        server = created
        serverButton.text = "Сервер для ПК: вкл"
        serverView.text = "На компьютере (та же сеть Wi-Fi) открой в браузере: http://${localIps()}:$port"
    }

    private fun checkForUpdate(silent: Boolean) {
        updateButton.isEnabled = false
        if (!silent) statusView.text = "Проверяю обновления…"
        updater.latest { release ->
            updateButton.isEnabled = true
            if (release == null) {
                if (!silent) statusView.text = "Не удалось проверить обновления"
                return@latest
            }
            if (release.number <= BuildConfig.VERSION_CODE) {
                if (!silent) statusView.text = "У вас последняя сборка (${BuildConfig.VERSION_CODE})"
                return@latest
            }
            newRelease = release
            updateButton.text = "Скачать сборку ${release.number}"
            statusView.text = "Доступна новая сборка ${release.number}"
        }
    }

    private fun onUpdateClicked() {
        val release = newRelease ?: return checkForUpdate(silent = false)
        val ready = downloadedApk
        if (ready != null && ready.exists()) {
            installUpdate(ready)
            return
        }
        updateButton.isEnabled = false
        statusView.text = "Скачиваю сборку ${release.number}…"
        updater.download(release) done@ { file ->
            updateButton.isEnabled = true
            if (file == null) {
                statusView.text = "Не удалось скачать сборку"
                return@done
            }
            downloadedApk = file
            updateButton.text = "Установить сборку ${release.number}"
            statusView.text = "Скачано. Устанавливаю…"
            installUpdate(file)
        }
    }

    private fun installUpdate(file: File) {
        if (!updater.canInstall()) {
            toast("Разрешите установку из неизвестных источников, затем нажмите кнопку ещё раз")
            updater.openInstallPermission()
            return
        }
        updater.install(file)
    }

    private fun localIps(): String =
        runCatching {
            NetworkInterface.getNetworkInterfaces().asSequence()
                .flatMap { it.inetAddresses.asSequence() }
                .filterIsInstance<Inet4Address>()
                .filter { !it.isLoopbackAddress }
                .joinToString("  или  ") { it.hostAddress ?: "" }
        }.getOrDefault("").ifEmpty { "<IP телефона>" }

    private fun EditText.number(fallback: Float): Float = text.toString().trim().toFloatOrNull() ?: fallback

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private companion object {
        const val WATCH_LIMIT = 180
        const val DEFAULT_LIMIT = "175"
        const val DEFAULT_PAUSE = "2"

        /** Nine blocks of twenty characters: a marker every twenty, so the last visible marker is the watch's limit. */
        val TEST_RULER: String = (1..9).joinToString("") { block ->
            val end = block * 20
            val marker = "[$end]"
            marker + ".".repeat(20 - marker.length)
        }
    }
}
