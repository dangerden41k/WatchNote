package com.koski.watchnote

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.widget.TextViewCompat
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : Activity() {

    private lateinit var textInput: EditText
    private lateinit var limitInput: EditText
    private lateinit var pauseInput: EditText
    private lateinit var pageSizeInput: EditText
    private lateinit var statusView: TextView
    private lateinit var sendButton: Button
    private lateinit var stopButton: Button
    private lateinit var nextButton: Button
    private lateinit var updateButton: Button

    private class Part(val title: String, val text: String)

    private val scope = MainScope()
    private val outbox = ArrayDeque<Part>()
    private var live = 0
    private var sentTotal = 0
    private var stopped = false
    private var sendJob: Job? = null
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

    override fun onResume() {
        super.onResume()
        // The outcome of an install attempt arrives while the system dialog covers the app.
        val results = getSharedPreferences(InstallReceiver.RESULT_PREFERENCES, MODE_PRIVATE)
        val result = results.getString(InstallReceiver.RESULT_KEY, null) ?: return
        results.edit().remove(InstallReceiver.RESULT_KEY).apply()
        statusView.text = result
    }

    override fun onDestroy() {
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
        // Everything but the action bar scrolls, so the keyboard can never squeeze the text field away.
        val content = LinearLayout(this)
        content.orientation = LinearLayout.VERTICAL
        content.addView(titleRow())
        textInput = editText("Вставьте или напишите текст")
        textInput.gravity = Gravity.TOP or Gravity.START
        content.addView(textInput, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(200)).apply {
            topMargin = dp(12)
        })
        content.addView(settingsCard(), below())
        content.addView(toolRow(), below())
        content.addView(clearNotificationsButton(), below())
        content.addView(footer(), below())

        val scroll = ScrollView(this)
        scroll.setFillViewport(true)
        scroll.addView(content)

        statusView = TextView(this)
        statusView.setTextColor(getColor(R.color.text_secondary))
        // A failed install reports its system message here, which needs more room than a status line.
        statusView.maxLines = 4
        statusView.ellipsize = TextUtils.TruncateAt.END

        sendButton = primaryButton("Отправить на часы")
        stopButton = secondaryButton("Стоп")
        stopButton.isEnabled = false
        val actions = LinearLayout(this)
        actions.orientation = LinearLayout.HORIZONTAL
        actions.addView(sendButton, weighted(1f, dp(8)))
        actions.addView(stopButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(16), dp(16), dp(16), dp(12))
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(statusView, below(dp(8)))
        root.addView(actions, below(dp(8)))
        nextButton = primaryButton("Дальше")
        nextButton.visibility = View.GONE
        root.addView(nextButton, below(0))

        setContentView(root)

        sendButton.setOnClickListener { sendFromDraft() }
        stopButton.setOnClickListener { stopSending() }
        nextButton.setOnClickListener { sendNextPage() }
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
        caption.text = "Символов в части (часы показывают до 180)  /  пауза между частями (сек)"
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

        val pageCaption = TextView(this)
        pageCaption.text = "Частей за раз (часы хранят не больше 10 уведомлений)"
        pageCaption.setTextColor(getColor(R.color.text_secondary))
        pageCaption.textSize = 13f
        pageSizeInput = numberField(prefs.getString("pageSize", null) ?: DEFAULT_PAGE)
        card.addView(pageCaption, below(dp(10)))
        card.addView(pageSizeInput, LinearLayout.LayoutParams(dp(96), LinearLayout.LayoutParams.WRAP_CONTENT))
        return card
    }

    private fun toolRow(): View {
        val rulerButton = secondaryButton("Тест лимита")
        rulerButton.setOnClickListener { textInput.setText(TEST_RULER) }
        val clearButton = secondaryButton("Очистить текст")
        clearButton.setOnClickListener { textInput.text.clear() }
        val row = LinearLayout(this)
        row.orientation = LinearLayout.HORIZONTAL
        row.addView(rulerButton, weighted(0.85f, dp(8)))
        row.addView(clearButton, weighted(1f, 0))
        return row
    }

    private fun clearNotificationsButton(): View {
        val button = secondaryButton("Убрать уведомления с телефона")
        button.setOnClickListener {
            if (sendJob?.isActive == true) return@setOnClickListener
            sender.clearAll()
            live = 0
            toast("Убрано")
            refill()
        }
        return button
    }

    private fun footer(): View {
        val versionView = TextView(this)
        versionView.text = "Сборка ${BuildConfig.VERSION_CODE}"
        versionView.setTextColor(getColor(R.color.text_secondary))
        updateButton = secondaryButton("Проверить обновления")
        val footer = LinearLayout(this)
        footer.orientation = LinearLayout.HORIZONTAL
        footer.gravity = Gravity.CENTER_VERTICAL
        footer.addView(versionView, weighted(1f, dp(8)))
        footer.addView(updateButton, weighted(1.3f, 0))
        return footer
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
        button.maxLines = 1
        button.ellipsize = TextUtils.TruncateAt.END
        button.minHeight = dp(48)
        button.minimumHeight = dp(48)
        button.setPadding(dp(10), 0, dp(10), 0)
        button.stateListAnimator = null
        // The label always stays on one line: it shrinks to fit the button instead of being clipped.
        TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(
            button, 11, 16, 1, TypedValue.COMPLEX_UNIT_SP)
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
            hideKeyboard()
            prefs.edit()
                .putString("limit", limitInput.text.toString())
                .putString("pause", pauseInput.text.toString())
                .putString("pageSize", pageSizeInput.text.toString())
                .apply()
        }
    }

    private fun hideKeyboard() {
        val input = getSystemService(InputMethodManager::class.java)
        input.hideSoftInputFromWindow(textInput.windowToken, 0)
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
        if (outbox.isEmpty()) sentTotal = 0
        val parts = Chunker.split(text, partLimit())
        parts.forEachIndexed { index, chunk ->
            outbox.addLast(Part(if (parts.size == 1) "На часы" else "[${index + 1}/${parts.size}]", chunk))
        }
        stopped = false
        refill()
        return true
    }

    /** The value is used as typed: by the user's ruler test the watch itself cuts a notification at 180 characters, so that is where the real limit lies. */
    private fun partLimit(): Int {
        val asked = limitInput.number(DEFAULT_LIMIT.toFloat()).toInt()
        val limit = asked.coerceIn(8, MAX_PART)
        if (limit != asked) limitInput.setText(limit.toString())
        return limit
    }

    private fun pauseMs(): Long =
        (pauseInput.number(DEFAULT_PAUSE.toFloat()).coerceIn(0f, 120f) * 1000).toLong()

    /** The watch keeps only ten notifications, so a few more than that would push out the first parts. */
    private fun pageSize(): Int = pageSizeInput.number(DEFAULT_PAGE.toFloat()).toInt().coerceIn(1, 10)

    /** Posts parts until the watch's notification list is full or nothing is left; the rest waits for «Дальше». */
    private fun refill() {
        if (sendJob?.isActive == true) return
        sendJob = scope.launch {
            try {
                while (live < pageSize() && outbox.isNotEmpty()) {
                    if (live > 0) delay(pauseMs())
                    val part = outbox.removeFirstOrNull() ?: break
                    sender.post(nextNotificationId++, part.title, part.text)
                    live++
                    sentTotal++
                    showProgress()
                }
            } finally {
                sendJob = null
                refreshControls()
            }
        }
        refreshControls()
    }

    private fun showProgress() {
        if (stopped) return
        val left = outbox.size
        statusView.text = when {
            left > 0 && live >= pageSize() ->
                "Часы заполнены: $live частей. Прочитали — нажмите «Дальше» (осталось $left)"
            left > 0 -> "Отправлено $live, осталось $left"
            sentTotal == 0 -> ""
            else -> "Готово: частей — $sentTotal"
        }
    }

    private fun refreshControls() {
        val busy = sendJob?.isActive == true
        sendButton.isEnabled = !busy
        stopButton.isEnabled = busy
        nextButton.visibility = if (!busy && outbox.isNotEmpty()) View.VISIBLE else View.GONE
        showProgress()
    }

    /** Mi Fitness drops a notification from the watch once it is gone from the phone, which frees the slots for the next parts. */
    private fun sendNextPage() {
        sender.clearAll()
        live = 0
        refill()
    }

    private fun stopSending() {
        stopped = true
        outbox.clear()
        sendJob?.cancel()
        statusView.text = "Остановлено: неотправленные части сброшены"
        nextButton.visibility = View.GONE
        sendButton.isEnabled = true
        stopButton.isEnabled = false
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
        // The install itself reports back through InstallReceiver; only a failure to start it lands here.
        val failure = runCatching { updater.install(file) }.exceptionOrNull()
        if (failure != null) toast("Не удалось запустить установку (${failure.javaClass.simpleName})")
    }

    private fun EditText.number(fallback: Float): Float = text.toString().trim().toFloatOrNull() ?: fallback

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    private companion object {
        /** Kept only so a mistyped number cannot produce a notification Android would refuse to show. */
        const val MAX_PART = 5000
        const val DEFAULT_LIMIT = "175"
        const val DEFAULT_PAUSE = "2"
        const val DEFAULT_PAGE = "9"

        /** Nine blocks of twenty characters: a marker every twenty, so the last visible marker is the watch's limit. */
        val TEST_RULER: String = (1..9).joinToString("") { block ->
            val end = block * 20
            val marker = "[$end]"
            marker + ".".repeat(20 - marker.length)
        }
    }
}
