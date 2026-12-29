package com.fastbridge

import android.content.Context
import java.io.*
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors

class FileModule(private val context: Context) {

    private var server: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()
    var onLog: ((String) -> Unit)? = null
    val port = 8080

    fun startServer() {
        if (server != null) return
        pool.execute {
            try {
                val s = ServerSocket(port)
                server = s
                onLog?.invoke("Upload server: http://<phone-ip>:$port")
                while (!s.isClosed) {
                    val client = s.accept()
                    pool.execute { handle(client) }
                }
            } catch (e: Exception) {
                onLog?.invoke("Server error: ${e.message}")
            }
        }
    }

    fun stopServer() {
        try { server?.close() } catch (_: Exception) {}
        server = null
    }

    private fun handle(socket: Socket) {
        try {
            socket.use { s ->
                val input = s.getInputStream().bufferedReader()
                val requestLine = input.readLine() ?: return
                val parts = requestLine.split(" ")
                if (parts.size < 2) return
                val path = parts[1]

                // consume headers
                var line: String?
                do { line = input.readLine() } while (!line.isNullOrEmpty())

                if (path.startsWith("/download/")) {
                    val name = path.removePrefix("/download/")
                    val file = File(context.filesDir, "uploads/$name")
                    if (!file.exists()) { send(s, 404, "text/plain", "Not found".toByteArray()); return }
                    send(s, 200, "application/octet-stream", file.readBytes(), filename = name)
                } else {
                    val html = buildUploadPage()
                    send(s, 200, "text/html", html.toByteArray())
                }
            }
        } catch (e: Exception) {
            onLog?.invoke("Client error: ${e.message}")
        }
    }

    private fun send(socket: Socket, code: Int, type: String, body: ByteArray, filename: String? = null) {
        val out = socket.getOutputStream()
        val status = when (code) { 200 -> "OK"; 404 -> "Not Found"; else -> "Error" }
        val hdr = buildString {
            append("HTTP/1.1 $code $status\r\n")
            append("Content-Type: $type\r\n")
            append("Content-Length: ${body.size}\r\n")
            if (filename != null) append("Content-Disposition: attachment; filename=\"$filename\"\r\n")
            append("Connection: close\r\n\r\n")
        }
        out.write(hdr.toByteArray())
        out.write(body)
        out.flush()
    }

    private fun buildUploadPage(): String {
        val files = File(context.filesDir, "uploads").listFiles()?.joinToString("\n") {
            "<li><a href=\"/download/${it.name}\">${it.name}</a> (${it.length()} bytes)</li>"
        } ?: ""
        return """
            <!doctype html><html><body>
            <h2>FastBridge Upload</h2>
            <form method="POST" action="/upload" enctype="multipart/form-data">
              <input type="file" name="file"><button type="submit">Upload</button>
            </form>
            <h3>Files</h3><ul>$files</ul>
            </body></html>
        """.trimIndent()
    }
}
