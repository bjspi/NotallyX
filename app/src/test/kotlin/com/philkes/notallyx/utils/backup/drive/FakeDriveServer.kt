package com.philkes.notallyx.utils.backup.drive

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URLDecoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import org.json.JSONArray
import org.json.JSONObject

/** Answers the Drive requests of [DriveApi] from memory. */
class FakeDriveServer : AutoCloseable {

    class StoredFile(val id: String, val metadata: JSONObject, var content: ByteArray) {
        var createdAt = 0L
    }

    private class Request(
        val method: String,
        val path: String,
        val token: String,
        val body: ByteArray,
    ) {
        val parameters =
            path
                .substringAfter('?', "")
                .split('&')
                .filter { it.isNotEmpty() }
                .associate { it.substringBefore('=') to decode(it.substringAfter('=')) }

        private fun decode(text: String) = URLDecoder.decode(text, "UTF-8")
    }

    private class Answer(
        val status: Int,
        val body: ByteArray = ByteArray(0),
        val location: String? = null,
    ) {
        constructor(json: JSONObject) : this(200, json.toString().toByteArray())
    }

    private val socket = ServerSocket(0)
    val baseUrl = "http://localhost:${socket.localPort}"

    val files = CopyOnWriteArrayList<StoredFile>()
    val requests = CopyOnWriteArrayList<String>()
    val validTokens = mutableSetOf("token")
    /** HTTP status and Google's reason, answered to every upload. */
    var uploadError: Pair<Int, String>? = null
    var damagesUploads = false
    var onUpload: () -> Unit = {}
    var onFolder: () -> Unit = {}
    var now = 1_000_000L

    val backups
        get() = files.filter { it.kind == "backup" }

    private var nextId = 1
    private val sessions = mutableMapOf<String, JSONObject>()

    init {
        thread(isDaemon = true) {
            while (true) {
                try {
                    socket.accept().use(::serve)
                } catch (_: SocketException) {
                    if (socket.isClosed) return@thread
                }
            }
        }
    }

    override fun close() = socket.close()

    fun addBackup(createdAt: Long, installation: String): StoredFile {
        val properties =
            JSONObject()
                .put("kind", "backup")
                .put("installation", installation)
                .put("device", "Old phone")
                .put("notes", "3")
        return store(JSONObject().put("name", "old.zip").put("appProperties", properties)).also {
            it.createdAt = createdAt
        }
    }

    private fun store(metadata: JSONObject, content: ByteArray = ByteArray(0)) =
        StoredFile("file${nextId++}", metadata, content).also {
            it.createdAt = now
            files.add(it)
        }

    private fun serve(client: Socket) {
        val request = client.getInputStream().readRequest()
        requests.add("${request.method} ${request.path.substringBefore('?')}")
        val answer = if (request.token in validTokens) answer(request) else error(401, "authError")
        val headers = buildString {
            append("HTTP/1.1 ${answer.status} Status\r\n")
            append("Content-Length: ${answer.body.size}\r\nConnection: close\r\n")
            answer.location?.let { append("Location: $it\r\n") }
            append("\r\n")
        }
        client.getOutputStream().apply {
            write(headers.toByteArray())
            write(answer.body)
            flush()
        }
    }

    private fun answer(request: Request): Answer {
        val path = request.path.substringBefore('?')
        val id = path.substringAfterLast('/')
        return when {
            path == "/drive/v3/about" ->
                Answer(JSONObject().put("user", JSONObject().put("emailAddress", "me@example.com")))
            request.method == "GET" && path == "/drive/v3/files" -> {
                val kind = request.parameters.getValue("q").substringAfter("value='")
                val found = files.filter { it.kind == kind.substringBefore("'") }
                Answer(JSONObject().put("files", JSONArray(found.map { it.toJson() })))
            }
            request.method == "POST" && path == "/drive/v3/files" -> {
                onFolder()
                Answer(store(JSONObject(String(request.body))).toJson())
            }
            path == "/upload/drive/v3/files" -> {
                uploadError?.let { (status, reason) ->
                    return error(status, reason)
                }
                val session = "session${nextId++}"
                sessions[session] = JSONObject(String(request.body))
                Answer(200, location = "$baseUrl/$session")
            }
            request.method == "PUT" -> {
                onUpload()
                val content = if (damagesUploads) byteArrayOf(1, 2, 3) else request.body
                Answer(store(sessions.getValue(id), content).toJson())
            }
            request.method == "DELETE" -> {
                files.removeIf { it.id == id }
                Answer(204)
            }
            else -> Answer(200, files.first { it.id == id }.content)
        }
    }

    private fun error(status: Int, reason: String): Answer {
        val errors = JSONArray().put(JSONObject().put("reason", reason))
        val error = JSONObject().put("code", status).put("message", reason).put("errors", errors)
        return Answer(status, JSONObject().put("error", error).toString().toByteArray())
    }

    private val StoredFile.kind
        get() = metadata.getJSONObject("appProperties").getString("kind")

    private fun StoredFile.toJson(): JSONObject {
        val time =
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.ROOT).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }
        return JSONObject(metadata.toString())
            .put("id", id)
            .put("createdTime", time.format(Date(createdAt)))
            .put("size", content.size.toString())
            .put("md5Checksum", content.md5())
    }

    private fun ByteArray.md5() =
        java.security.MessageDigest.getInstance("MD5").digest(this).joinToString("") {
            "%02x".format(it)
        }

    private fun InputStream.readRequest(): Request {
        val (method, path) = readLine().split(' ')
        val headers = generateSequence { readLine().ifEmpty { null } }.toList()
        fun header(name: String) =
            headers
                .firstOrNull { it.startsWith("$name:", ignoreCase = true) }
                ?.substringAfter(':')
                ?.trim()
        val body = ByteArray(header("Content-Length")?.toInt() ?: 0)
        var read = 0
        while (read < body.size) read += read(body, read, body.size - read)
        return Request(
            method,
            path,
            header("Authorization").orEmpty().removePrefix("Bearer "),
            body,
        )
    }

    private fun InputStream.readLine(): String {
        val line = ByteArrayOutputStream()
        while (true) {
            val byte = read()
            if (byte == -1 || byte == '\n'.code) break
            if (byte != '\r'.code) line.write(byte)
        }
        return line.toString("UTF-8")
    }
}
