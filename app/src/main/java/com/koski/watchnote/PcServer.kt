package com.koski.watchnote

import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder

/** Tiny web page served on the local network so a PC can send text to the watch. */
class PcServer(private val onText: (String) -> Unit) {

    private var socket: ServerSocket? = null
    private var acceptJob: Job? = null

    /** Starts listening and returns the chosen port. Throws IOException if it cannot listen. */
    fun start(scope: CoroutineScope): Int {
        val server = ServerSocket(0, 8)
        socket = server
        acceptJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                val client = runCatching { server.accept() }.getOrNull() ?: break
                launch(Dispatchers.IO) { runCatching { handle(client) } }
            }
        }
        return server.localPort
    }

    fun stop() {
        acceptJob?.cancel()
        socket?.close()
        socket = null
    }

    private fun handle(client: Socket) {
        client.use { connection ->
            connection.soTimeout = 15_000
            val input = BufferedInputStream(connection.getInputStream(), 8192)
            val output = connection.getOutputStream()
            val (head, body) = readRequest(input) ?: return

            if (!head.startsWith("POST")) {
                respond(output, PAGE)
                return
            }

            val text = body.toString(Charsets.UTF_8).split('&')
                .map { it.split('=', limit = 2) }
                .firstOrNull { it.size == 2 && it[0] == "text" }
                ?.let { URLDecoder.decode(it[1], "UTF-8") }
                .orEmpty()
            val count = Chunker.split(text, DEFAULT_LIMIT).size
            if (count > 0) Handler(Looper.getMainLooper()).post { onText(text) }

            respond(
                output,
                if (count > 0) "Принято: частей — $count. Смотри телефон и часы."
                else "Пустой текст."
            )
        }
    }

    private fun readRequest(input: InputStream): Pair<String, ByteArray>? {
        val header = ByteArrayOutputStream()
        var tail = 0
        while (true) {
            val byte = input.read()
            if (byte < 0) return null
            header.write(byte)
            tail = (tail shl 8) or byte
            if (tail == CRLF_CRLF) break
            if (header.size() > MAX_HEADER) throw IOException("Header too large")
        }
        val head = header.toString("ISO-8859-1")
        val length = Regex("(?i)content-length:\\s*(\\d+)")
            .find(head)?.groupValues?.get(1)?.toIntOrNull() ?: 0
        val body = ByteArray(length.coerceIn(0, MAX_BODY))
        DataInputStream(input).readFully(body)
        return head to body
    }

    private fun respond(output: OutputStream, message: String) {
        val bytes = wrap(message).toByteArray(Charsets.UTF_8)
        val head = "HTTP/1.1 200 OK\r\n" +
            "Content-Type: text/html; charset=utf-8\r\n" +
            "Content-Length: ${bytes.size}\r\n" +
            "Connection: close\r\n" +
            "\r\n"
        output.write(head.toByteArray(Charsets.ISO_8859_1))
        output.write(bytes)
        output.flush()
    }

    private companion object {
        const val DEFAULT_LIMIT = 60
        const val MAX_HEADER = 64 * 1024
        const val MAX_BODY = 2_000_000
        const val CRLF_CRLF = 0x0D0A0D0A

        private const val STYLE = "<style>" +
            "body{font-family:sans-serif;max-width:720px;margin:2em auto;padding:0 1em}" +
            "textarea{width:100%;height:40vh;font-size:16px;box-sizing:border-box}" +
            "button{font-size:18px;padding:.5em 1.5em;margin-top:.5em}" +
            "</style>"

        private const val PAGE = "<!doctype html><html lang=\"ru\"><head>" +
            "<meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">" +
            "<title>На часы</title>" + STYLE + "</head><body>" +
            "<h2>Отправить на часы</h2>" +
            "<form method=\"post\" action=\"/\"><textarea name=\"text\" placeholder=\"Текст...\" autofocus></textarea>" +
            "<br><button type=\"submit\">Отправить</button></form></body></html>"

        private fun wrap(message: String): String =
            "<!doctype html><html lang=\"ru\"><head><meta charset=\"utf-8\">" +
                "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">" +
                "<title>На часы</title>" + STYLE + "</head><body><p>" + message +
                "</p><p><a href=\"/\">Отправить ещё</a></p></body></html>"
    }
}
