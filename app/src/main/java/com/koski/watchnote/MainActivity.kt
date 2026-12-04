package com.koski.watchnote

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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

    private val scope = MainScope()
    private val pending = ArrayDeque<String>()
    private var sendJob: Job? = null
    private var server: PcServer? = null
    private var nextNotificationId = 100_000
    private val sender by lazy { Sender(this) }
    private val prefs by lazy { getSharedPreferences("settings", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        sender.ensureChannel()
        askForNotificationPermission()
        buildUi()
        handleShare(intent)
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
        fun row() = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun weighted(width: Float) = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, width)
            .apply { marginEnd = dp(8) }

        fun numberField(value: String) = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText(value)
            layoutParams = weighted(1f)
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(32))
        }
        root.addView(TextView(this).apply {
            text = "На часы"
            setTextAppearance(android.R.attr.textAppearanceLarge)
        })
        root.addView(TextView(this).apply {
            text = "Символов в части  /  пауза между частями (сек)"
            setPadding(0, dp(12), 0, dp(4))
        })
        root.addView(row().apply {
            addView(numberField(prefs.getString("limit", null) ?: DEFAULT_LIMIT).also { limitInput = it })
            addView(numberField(prefs.getString("pause", null) ?: DEFAULT_PAUSE).also { pauseInput = it })
        })
        textInput = EditText(this).apply {
            hint = "Вставьте или напишите текст"
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 6
        }
        root.addView(textInput, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        sendButton = button("Отправить на часы")
        stopButton = button("Стоп")
        stopButton.isEnabled = false
        root.addView(row().apply {
            addView(sendButton, weighted(1f))
            addView(stopButton, weighted(1f))
        })
        root.addView(button("Тест лимита").also { view ->
            view.setOnClickListener { textInput.setText(TEST_RULER) }
        })
        root.addView(button("Убрать все уведомления с телефона").also { view ->
            view.setOnClickListener { sender.clearAll(); toast("Убрано") }
        })
        serverButton = button("Сервер для ПК: выкл")
        root.addView(serverButton)
        serverView = TextView(this)
        root.addView(serverView)
        statusView = TextView(this).apply { setPadding(0, dp(12), 0, 0) }
        root.addView(statusView)
        setContentView(root)

        sendButton.setOnClickListener { sendFromDraft() }
        stopButton.setOnClickListener { stopSending() }
        serverButton.setOnClickListener { toggleServer() }
    }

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
        val limit = limitInput.number(DEFAULT_LIMIT.toFloat()).toInt().coerceIn(8, 2_000)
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

    private fun button(label: String): Button = Button(this).apply { text = label }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private companion object {
        const val DEFAULT_LIMIT = "60"
        const val DEFAULT_PAUSE = "2"

        /** Nine dots and a marker per ten characters: the last visible marker tells the real limit. */
        val TEST_RULER: String = (1..150).joinToString("") { if (it % 10 == 0) "[${it / 10}]" else "." }
    }
}
