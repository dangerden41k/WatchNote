package com.koski.watchnote

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/** Checks the project's GitHub Releases and downloads a newer build. */
class Updater(private val context: Context) {

    data class Release(val number: Int, val apkUrl: String)

    private val mainHandler = Handler(Looper.getMainLooper())
    private val apkFile: File get() = File(context.cacheDir, APK_NAME)

    /** Calls onResult on the main thread with the latest release, or null if it cannot be fetched. */
    fun latest(onResult: (Release?) -> Unit) {
        thread {
            val release = runCatching { fromApi() ?: fromReleasePage() }.getOrNull()
            mainHandler.post { onResult(release) }
        }
    }

    /** Downloads the APK into the app cache; calls onDone on the main thread with the file or null. */
    fun download(release: Release, onDone: (File?) -> Unit) {
        thread {
            val file = runCatching { downloadApk(release.apkUrl) }.getOrNull()
            mainHandler.post { onDone(file) }
        }
    }

    fun canInstall(): Boolean = context.packageManager.canRequestPackageInstalls()

    fun openInstallPermission() {
        val uri = Uri.parse("package:${context.packageName}")
        context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, uri))
    }

    fun install(file: File) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val intent = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
    }

    private fun fromApi(): Release? {
        val connection = URL(API_URL).openConnection() as HttpURLConnection
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        try {
            if (connection.responseCode != 200) return null
            val json = JSONObject(connection.inputStream.bufferedReader().readText())
            val number = json.optString("tag_name").removePrefix("build-").toIntOrNull() ?: return null
            val assets = json.optJSONArray("assets") ?: return null
            val url = assets.optJSONObject(0)?.optString("browser_download_url") ?: return null
            if (url.isBlank()) return null
            return Release(number, url)
        } finally {
            connection.disconnect()
        }
    }

    /**
     * GitHub allows an anonymous address only sixty API requests per hour, which a shared VPN exhausts.
     * The public release page has no such limit and redirects to the newest release.
     */
    private fun fromReleasePage(): Release? {
        val connection = URL(RELEASES_URL).openConnection() as HttpURLConnection
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        try {
            if (connection.responseCode != 200) return null
            val number = Regex("""/releases/tag/build-(\d+)""")
                .find(connection.url.toString())?.groupValues?.get(1)?.toIntOrNull() ?: return null
            return Release(number, "$DOWNLOAD_BASE/build-$number/$APK_ASSET")
        } finally {
            connection.disconnect()
        }
    }

    private fun downloadApk(url: String): File {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        try {
            if (connection.responseCode != 200) throw IllegalStateException("HTTP ${connection.responseCode}")
            val target = apkFile
            target.outputStream().use { output -> connection.inputStream.use { it.copyTo(output) } }
            return target
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val API_URL = "https://api.github.com/repos/dangerden41k/WatchNote/releases/latest"
        const val RELEASES_URL = "https://github.com/dangerden41k/WatchNote/releases/latest"
        const val DOWNLOAD_BASE = "https://github.com/dangerden41k/WatchNote/releases/download"
        const val APK_ASSET = "WatchNote.apk"
        const val APK_NAME = "update.apk"
        const val TIMEOUT_MS = 15_000
    }
}
