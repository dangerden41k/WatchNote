package com.koski.watchnote

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.widget.Toast

/** Gets the outcome of the install session and opens the system's confirmation dialog when asked. */
class InstallReceiver : BroadcastReceiver() {

    @Suppress("DEPRECATION")
    override fun onReceive(context: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                    ?: return report(context, "Система не предложила подтвердить установку")
                runCatching { context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { report(context, "Не удалось открыть окно установки") }
            }
            PackageInstaller.STATUS_SUCCESS -> report(context, "Готово: новая сборка установлена")
            else -> {
                val detail = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)?.let { " ($it)" }.orEmpty()
                report(context, "Не удалось установить: ${reason(status)}$detail")
            }
        }
    }

    /** Keeps the text for MainActivity to show in its status line, and shows it at once. */
    private fun report(context: Context, text: String) {
        context.getSharedPreferences(RESULT_PREFERENCES, Context.MODE_PRIVATE)
            .edit().putString(RESULT_KEY, text).commit()
        Toast.makeText(context, text, Toast.LENGTH_LONG).show()
    }

    private fun reason(status: Int) = when (status) {
        PackageInstaller.STATUS_FAILURE_BLOCKED -> "заблокировано системой"
        PackageInstaller.STATUS_FAILURE_ABORTED -> "отменено"
        PackageInstaller.STATUS_FAILURE_INVALID -> "файл повреждён"
        PackageInstaller.STATUS_FAILURE_CONFLICT -> "конфликт с установленной версией"
        PackageInstaller.STATUS_FAILURE_STORAGE -> "не хватает места"
        PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "несовместимо с устройством"
        PackageInstaller.STATUS_FAILURE_TIMEOUT -> "истекло время ожидания"
        else -> "ошибка $status"
    }

    companion object {
        const val ACTION_COMMIT = "com.koski.watchnote.INSTALL_COMMIT"
        const val RESULT_PREFERENCES = "install_result"
        const val RESULT_KEY = "text"
    }
}
