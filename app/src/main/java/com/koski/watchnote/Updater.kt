package com.koski.watchnote

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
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

    /**
     * Streams the APK into a system install session, so no other app has to read the cached file.
     * The outcome arrives in InstallReceiver.
     */
    fun install(file: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        val sessionId = installer.createSession(params)
        val result = Intent(context, InstallReceiver::class.java).setAction(InstallReceiver.ACTION_COMMIT)
        val sender = PendingIntent.getBroadcast(
            context, sessionId, result,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        ).intentSender
        val session = installer.openSession(sessionId)
        try {
            session.openWrite("base.apk", 0, file.length()).use { output ->
                file.inputStream().use { input -> input.copyTo(output) }
                session.fsync(output)
            }
            session.commit(sender)
        } catch (failure: Exception) {
            // A half-written session would stay reserved until the next reboot.
            runCatching { session.abandon() }
            throw failure
        } finally {
            session.close()
        }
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
            // A dropped connection leaves a short file, which would otherwise only fail inside the installer.
            val expected = connection.contentLengthLong
            if (expected >= 0 && target.length() != expected) throw IllegalStateException("loaded ${target.length()} of $expected bytes")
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
