package com.fastbridge

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import java.io.*
import java.net.*
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

data class FileItem(val file: File, val name: String, val size: Long, val modified: Long)

interface UploadCallback {
    fun onProgress(sent: Long, total: Long)
    fun onSuccess()
    fun onCancelled()
    fun onError(message: String)
}

interface CloudCallback {
    fun onProgress(sent: Long, total: Long)
    fun onSuccess(url: String)
    fun onError(message: String)
}

class CancelToken {
    val cancelled = AtomicBoolean(false)
    @Volatile private var conn: HttpURLConnection? = null
    fun attach(c: HttpURLConnection) { conn = c }
    fun cancel() {
        cancelled.set(true)
        try { conn?.disconnect() } catch (_: Exception) {}
    }
}

class FileModule(private val context: Context) {
    private val receivedDir = File(context.filesDir, "received").apply { mkdirs() }
    private var server: ServerSocket? = null
    private val pool = Executors.newCachedThreadPool()
    private val main = Handler(Looper.getMainLooper())

    val port = 8080
    var onLog: ((String) -> Unit)? = null
    var onReceivedChanged: (() -> Unit)? = null
    var onReceiveProgress: ((String, Long, Long) -> Unit)? = null

    fun startServer() {
        if (server != null) return
        pool.execute {
            try {
                val s = ServerSocket(port)
                server = s
                onLog?.invoke("Upload server: http://" + localIp() + ":" + port)
                while (!s.isClosed) {
                    val client = s.accept()
                    pool.execute { handleClient(client) }
                }
            } catch (e: Exception) {
                onLog?.invoke("Server error: " + e.message)
            }
        }
    }

    fun stopServer() {
        try { server?.close() } catch (_: Exception) {}
        server = null
    }

    fun listReceived(): List<FileItem> =
        receivedDir.listFiles()
            ?.filter { it.isFile && !it.name.endsWith(".part") }
            ?.sortedByDescending { it.lastModified() }
            ?.map { FileItem(it, it.name, it.length(), it.lastModified()) }
            ?: emptyList()

    fun localIp(): String {
        return try {
            NetworkInterface.getNetworkInterfaces().toList()
                .flatMap { it.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .firstOrNull { !it.isLoopbackAddress && it.hostAddress != null }
                ?.hostAddress ?: "phone-ip"
        } catch (_: Exception) { "phone-ip" }
    }

    private fun handleClient(socket: Socket) {
        try {
            socket.use { s ->
                s.soTimeout = 30000
                val input = BufferedInputStream(s.getInputStream())
                val requestLine = readLine(input) ?: return
                val parts = requestLine.split(" ")
                if (parts.size < 2) return
                val method = parts[0]
                val rawPath = parts[1]
                val path = rawPath.substringBefore("?")
                val query = rawPath.substringAfter("?", "")

                val headers = mutableMapOf<String, String>()
                while (true) {
                    val line = readLine(input) ?: break
                    if (line.isEmpty()) break
                    val idx = line.indexOf(':')
                    if (idx > 0) headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                }

                val out = s.getOutputStream()
                when {
                    method == "GET" && (path == "/" || path == "/index.html") -> {
                        sendBytes(out, 200, "text/html; charset=utf-8", buildUploadPage().toByteArray())
                    }
                    method == "GET" && path.startsWith("/download/") -> {
                        val name = decode(path.removePrefix("/download/"))
                        val f = File(receivedDir, name)
                        if (f.exists() && f.isFile) sendFile(out, f, 200) else sendText(out, 404, "Not found")
                    }
                    method == "POST" && (path == "/upload" || path == "/upload/") -> {
                        handleUpload(input, out, headers, query)
                    }
                    else -> sendText(out, 404, "Not found")
                }
            }
        } catch (e: Exception) {
            onLog?.invoke("Client error: " + e.message)
        }
    }

    private fun handleUpload(input: BufferedInputStream, out: OutputStream, headers: Map<String, String>, query: String) {
        val len = headers["content-length"]?.toLongOrNull() ?: 0L
        val nameParam = query.split("&").map { it.split("=", limit = 2) }
            .firstOrNull { it.size == 2 && it[0] == "name" }?.get(1)
        val name = sanitize(nameParam?.let { decode(it) } ?: ("received_" + System.currentTimeMillis() + ".bin"))
        val dest = File(receivedDir, name)
        val tmp = File(receivedDir, name + ".part")
        try {
            FileOutputStream(tmp).use { fos ->
                var remaining = len
                val buf = ByteArray(64 * 1024)
                var total = 0L
                while (remaining > 0) {
                    val n = input.read(buf, 0, minOf(buf.size.toLong(), remaining).toInt())
                    if (n <= 0) break
                    fos.write(buf, 0, n)
                    remaining -= n
                    total += n
                    val t = total
                    main.post { onReceiveProgress?.invoke("Receiving...", t, len) }
                }
            }
            if (dest.exists()) dest.delete()
            tmp.renameTo(dest)
            main.post { onReceivedChanged?.invoke() }
            sendText(out, 200, "OK")
        } catch (e: Exception) {
            try { tmp.delete() } catch (_: Exception) {}
            sendText(out, 500, "Upload error: " + e.message)
        }
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        var prev = -1
        while (true) {
            val c = input.read()
            if (c == -1) return if (sb.isEmpty()) null else sb.toString()
            if (c == '\n'.code) {
                if (prev == '\r'.code && sb.isNotEmpty()) sb.deleteCharAt(sb.length - 1)
                return sb.toString()
            }
            sb.append(c.toChar())
            prev = c
        }
    }

    private fun sendFile(out: OutputStream, file: File, code: Int) {
        val len = file.length()
        val hdr = "HTTP/1.1 " + code + " OK\r\n" +
            "Content-Type: application/octet-stream\r\n" +
            "Content-Length: " + len + "\r\n" +
            "Content-Disposition: attachment; filename=\"" + file.name + "\"\r\n" +
            "Connection: close\r\n\r\n"
        out.write(hdr.toByteArray())
        FileInputStream(file).use { fis ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = fis.read(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
            }
        }
        out.flush()
    }

    private fun sendBytes(out: OutputStream, code: Int, contentType: String, body: ByteArray) {
        val hdr = "HTTP/1.1 " + code + " OK\r\n" +
            "Content-Type: " + contentType + "\r\n" +
            "Content-Length: " + body.size + "\r\n" +
            "Connection: close\r\n\r\n"
        out.write(hdr.toByteArray())
        out.write(body)
        out.flush()
    }

    private fun sendText(out: OutputStream, code: Int, msg: String) {
        val status = if (code == 200) "OK" else if (code == 404) "Not Found" else "Error"
        val body = msg.toByteArray()
        val hdr = "HTTP/1.1 " + code + " " + status + "\r\n" +
            "Content-Type: text/plain\r\n" +
            "Content-Length: " + body.size + "\r\n" +
            "Connection: close\r\n\r\n"
        out.write(hdr.toByteArray())
        out.write(body)
        out.flush()
    }

    private fun buildUploadPage(): String {
        val filesHtml = listReceived().joinToString("\n") { f ->
            val kb = String.format("%.1f KB", f.size / 1024.0)
            "<div class='row'><span>" + f.name + "</span><span>" + kb + "</span><a href='/download/" + encode(f.name) + "'>Download</a></div>"
        }
        return """
<!doctype html>
<html><head><meta name="viewport" content="width=device-width,initial-scale=1">
<title>FastBridge File Hub</title>
<style>
body{margin:0;background:#080A09;color:#E9F5E4;font-family:-apple-system,BlinkMacSystemFont,sans-serif;padding:24px}
.card{background:#111513;border:1px solid rgba(200,255,54,.25);border-radius:20px;padding:22px;max-width:720px;margin:0 auto}
h1{font-size:22px;margin:0 0 6px;color:#C8FF36;letter-spacing:.04em}
p{color:#8A968C;font-size:13px;margin:0 0 18px}
button{background:#C8FF36;color:#080A09;border:0;border-radius:12px;padding:11px 20px;font-weight:700;cursor:pointer}
.row{display:flex;justify-content:space-between;align-items:center;padding:10px 12px;background:#0D110F;border-radius:10px;margin-bottom:8px;font-size:13px;border:1px solid rgba(255,255,255,.05)}
a{color:#C8FF36;text-decoration:none;font-weight:600}
</style></head><body>
<div class="card">
<h1>FASTBRIDGE FILE HUB</h1>
<p>Select files from Mac to send to Android over local Wi-Fi. They appear instantly in the app.</p>
<input type="file" id="f" multiple>
<button onclick="up()">UPLOAD TO ANDROID</button>
<div id="st" style="margin:12px 0;color:#C8FF36;font-size:12px"></div>
""".trimIndent() + (if (filesHtml.isEmpty()) "<p style='margin:0'>No received files yet.</p>" else filesHtml) + """
</div>
<script>
async function up(){
  const files=document.getElementById('f').files;
  const st=document.getElementById('st');
  for(const file of files){
    st.textContent='Uploading '+file.name+' ...';
    await fetch('/upload?name='+encodeURIComponent(file.name),{method:'POST',body:file});
  }
  st.textContent='Done. Reloading...';
  setTimeout(()=>location.reload(),600);
}
</script></body></html>
"""
    }

    private fun sanitize(name: String): String =
        name.replace("\\", "_").replace("/", "_").replace("..", "_").take(180)

    private fun encode(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun decode(s: String) = java.net.URLDecoder.decode(s, "UTF-8")

    companion object {
        fun queryFileInfo(context: Context, uri: Uri): Pair<String, Long> {
            var name = "file_" + System.currentTimeMillis()
            var size = -1L
            try {
                context.contentResolver.query(
                    uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null
                )?.use { c ->
                    if (c.moveToFirst()) {
                        val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val si = c.getColumnIndex(OpenableColumns.SIZE)
                        if (ni >= 0 && !c.isNull(ni)) name = c.getString(ni)
                        if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
                    }
                }
            } catch (_: Exception) {}
            return name to size
        }

        fun uploadToMac(
            context: Context, uri: Uri, name: String, size: Long,
            host: String, port: Int, callback: UploadCallback
        ): CancelToken {
            val token = CancelToken()
            Thread {
                val conn: HttpURLConnection = try {
                    val url = URL("http://" + host + ":" + port + "/upload?name=" + URLEncoder.encode(name, "UTF-8"))
                    (url.openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        doOutput = true
                        connectTimeout = 8000
                        readTimeout = 30000
                        setRequestProperty("Content-Type", "application/octet-stream")
                        if (size in 1..Int.MAX_VALUE) setFixedLengthStreamingMode(size.toInt())
                        else setChunkedStreamingMode(16 * 1024)
                    }
                } catch (e: Exception) {
                    callback.onError(e.message ?: "Connection error")
                    return@Thread
                }
                token.attach(conn)
                try {
                    val ins = context.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open file")
                    ins.use { input ->
                        conn.outputStream.use { out ->
                            val buf = ByteArray(16 * 1024)
                            var sent = 0L
                            while (true) {
                                if (token.cancelled.get()) { callback.onCancelled(); return@Thread }
                                val n = input.read(buf)
                                if (n <= 0) break
                                out.write(buf, 0, n)
                                sent += n
                                callback.onProgress(sent, if (size > 0) size else sent)
                            }
                            out.flush()
                        }
                    }
                    val code = conn.responseCode
                    if (code in 200..299) callback.onSuccess() else callback.onError("HTTP " + code)
                } catch (e: Exception) {
                    if (token.cancelled.get()) callback.onCancelled()
                    else callback.onError(e.message ?: "Upload failed")
                } finally {
                    try { conn.disconnect() } catch (_: Exception) {}
                }
            }.start()
            return token
        }

        fun uploadToCloud(
            context: Context, uri: Uri, name: String, size: Long, callback: CloudCallback
        ) {
            Thread {
                try {
                    val safe = name.replace("\"", "_")
                    val boundary = "----FastBridge" + System.currentTimeMillis()
                    val head = ("--" + boundary + "\r\n" +
                        "Content-Disposition: form-data; name=\"file\"; filename=\"" + safe + "\"\r\n" +
                        "Content-Type: application/octet-stream\r\n\r\n").toByteArray()
                    val tail = ("\r\n--" + boundary + "--\r\n").toByteArray()
                    val conn = (URL("https://temp.sh/upload").openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        doOutput = true
                        connectTimeout = 15000
                        readTimeout = 60000
                        setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary)
                        setRequestProperty("User-Agent", "FastBridge/3.0")
                    }
                    val totalLen = if (size > 0) head.size.toLong() + size + tail.size else -1
                    if (totalLen in 1..Int.MAX_VALUE) conn.setFixedLengthStreamingMode(totalLen.toInt())
                    else conn.setChunkedStreamingMode(32 * 1024)
                    val ins = context.contentResolver.openInputStream(uri) ?: throw IOException("Cannot open file")
                    ins.use { input ->
                        conn.outputStream.use { out ->
                            out.write(head)
                            val buf = ByteArray(32 * 1024)
                            var sent = 0L
                            while (true) {
                                val n = input.read(buf)
                                if (n <= 0) break
                                out.write(buf, 0, n)
                                sent += n
                                callback.onProgress(sent, if (size > 0) size else sent)
                            }
                            out.write(tail)
                            out.flush()
                        }
                    }
                    val code = conn.responseCode
                    val resp = conn.inputStream.bufferedReader().use { it.readText() }.trim()
                    if (code in 200..299 && resp.startsWith("http")) {
                        callback.onSuccess(resp)
                    } else {
                        callback.onError("Cloud HTTP $code $resp")
                    }
                } catch (e: Exception) {
                    callback.onError(e.message ?: "Cloud upload failed")
                }
            }.start()
        }
    }

    fun downloadFromUrl(urlStr: String, cb: (Boolean, String) -> Unit) {
        Thread {
            try {
                var current = urlStr.trim()
                var conn: HttpURLConnection? = null
                var hops = 0
                while (hops < 6) {
                    val c = (URL(current).openConnection() as HttpURLConnection).apply {
                        instanceFollowRedirects = false
                        connectTimeout = 15000
                        readTimeout = 30000
                        setRequestProperty("User-Agent", "Mozilla/5.0 FastBridge")
                    }
                    val code = c.responseCode
                    if (code in 300..399) {
                        val loc = c.getHeaderField("Location")
                        c.disconnect()
                        if (loc != null) {
                            current = if (loc.startsWith("http")) loc else URL(URL(current), loc).toString()
                            hops++
                            continue
                        }
                    }
                    conn = c
                    break
                }
                val c = conn ?: throw IOException("Redirect failed")
                if (c.responseCode !in 200..299) throw IOException("HTTP " + c.responseCode)
                val cd = c.getHeaderField("Content-Disposition")
                val urlName = current.substringBefore("?").substringAfterLast("/")
                var name = if (urlName.contains(".") && !urlName.startsWith("http")) urlName else "mac_file_" + System.currentTimeMillis()
                if (cd != null) {
                    val m = Regex("filename=\"?([^\";]+)\"?").find(cd)
                    if (m != null) name = m.groupValues[1]
                }
                name = sanitize(decode(name))
                val tmp = File(receivedDir, name + ".part")
                val dest = File(receivedDir, name)
                c.inputStream.use { ins ->
                    FileOutputStream(tmp).use { fos ->
                        val buf = ByteArray(65536)
                        while (true) {
                            val n = ins.read(buf)
                            if (n <= 0) break
                            fos.write(buf, 0, n)
                        }
                    }
                }
                if (dest.exists()) dest.delete()
                tmp.renameTo(dest)
                main.post { onReceivedChanged?.invoke() }
                cb(true, name)
            } catch (e: Exception) {
                cb(false, e.message ?: "Download failed")
            }
        }.start()
    }
}
