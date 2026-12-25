package com.philkes.notallyx.utils.backup.drive

import android.net.Uri
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Only grants access to files the app created itself, the rest of the Drive stays invisible. */
const val DRIVE_SCOPE = "https://www.googleapis.com/auth/drive.file"

private const val FOLDER_NAME = "NotallyX"
private const val FOLDER_MIME_TYPE = "application/vnd.google-apps.folder"
private const val ZIP_MIME_TYPE = "application/zip"
private const val FILE_FIELDS = "id,name,createdTime,size,md5Checksum,appProperties"
private const val TIMEOUT_MILLIS = 60_000
private const val TRANSFER_BUFFER_SIZE = 64 * 1024

data class DriveBackup(
    val id: String,
    val name: String,
    val createdAt: Long,
    val size: Long,
    val md5: String?,
    val installation: String?,
    val device: String?,
    val notes: Int?,
    /** Attachments that belong to the notes but were not found on the phone. */
    val missingAttachments: Int = 0,
)

class DriveHttpException(val status: Int, val reason: String?, message: String) :
    IOException("Google Drive answered with $status ($reason): $message")

/** The few calls of the Drive REST API (v3) that backups need. */
class DriveApi(private val accessToken: String, private val baseUrl: String = GOOGLE_APIS) {

    suspend fun accountEmail(): String =
        json("GET", url("drive/v3/about", "fields" to "user(emailAddress)"))
            .getJSONObject("user")
            .getString("emailAddress")

    suspend fun findOrCreateFolder(): String {
        val query = "appProperties has { key='kind' and value='folder' } and trashed = false"
        val found =
            json("GET", url("drive/v3/files", "q" to query, "fields" to "files(id)"))
                .getJSONArray("files")
        if (found.length() > 0) return found.getJSONObject(0).getString("id")
        val folder =
            JSONObject()
                .put("name", FOLDER_NAME)
                .put("mimeType", FOLDER_MIME_TYPE)
                .put("appProperties", JSONObject().put("kind", "folder"))
        return json("POST", url("drive/v3/files", "fields" to "id"), folder).getString("id")
    }

    /** Backups of all devices, also those the user moved to another folder. */
    suspend fun listBackups(): List<DriveBackup> {
        val query = "appProperties has { key='kind' and value='backup' } and trashed = false"
        val backups = mutableListOf<DriveBackup>()
        var pageToken: String? = null
        do {
            val parameters =
                listOfNotNull(
                    "q" to query,
                    "fields" to "nextPageToken,files($FILE_FIELDS)",
                    "pageSize" to "1000",
                    pageToken?.let { "pageToken" to it },
                )
            val page = json("GET", url("drive/v3/files", *parameters.toTypedArray()))
            val files = page.getJSONArray("files")
            repeat(files.length()) { backups.add(files.getJSONObject(it).toDriveBackup()) }
            pageToken = page.optString("nextPageToken").ifEmpty { null }
        } while (pageToken != null)
        return backups.sortedByDescending { it.createdAt }
    }

    suspend fun upload(
        file: File,
        name: String,
        folderId: String,
        installation: String,
        device: String,
        notes: Int,
        missingAttachments: Int,
    ): DriveBackup {
        val metadata =
            JSONObject()
                .put("name", name)
                .put("mimeType", ZIP_MIME_TYPE)
                .put("parents", JSONArray().put(folderId))
                .put(
                    "appProperties",
                    JSONObject()
                        .put("kind", "backup")
                        .put("installation", installation)
                        .put("device", device)
                        .put("notes", notes.toString())
                        .put("missingAttachments", missingAttachments.toString()),
                )
        val start =
            url("upload/drive/v3/files", "uploadType" to "resumable", "fields" to FILE_FIELDS)
        val headers =
            mapOf(
                "X-Upload-Content-Type" to ZIP_MIME_TYPE,
                "X-Upload-Content-Length" to file.length().toString(),
            )
        val session =
            request("POST", start, metadata.toString().toByteArray(), headers) { connection ->
                connection.getHeaderField("Location")
                    ?: throw IOException("Google Drive did not start the upload")
            }
        return withConnection("PUT", session, mapOf("Content-Type" to ZIP_MIME_TYPE)) { connection
            ->
            connection.doOutput = true
            connection.setFixedLengthStreamingMode(file.length())
            file.inputStream().use { input ->
                connection.outputStream.use { input.copyToCancellable(it) }
            }
            connection.requireSuccess()
            JSONObject(connection.inputStream.readText()).toDriveBackup()
        }
    }

    suspend fun download(id: String, target: File, onProgress: (bytes: Long) -> Unit = {}) {
        request("GET", url("drive/v3/files/$id", "alt" to "media")) { connection ->
            connection.inputStream.use { input ->
                target.outputStream().use { input.copyToCancellable(it, onProgress) }
            }
        }
    }

    suspend fun delete(id: String) {
        request("DELETE", url("drive/v3/files/$id")) {}
    }

    private fun url(path: String, vararg parameters: Pair<String, String>): String {
        val builder = Uri.parse("$baseUrl/$path").buildUpon()
        parameters.forEach { (name, value) -> builder.appendQueryParameter(name, value) }
        return builder.build().toString()
    }

    private suspend fun json(method: String, url: String, body: JSONObject? = null): JSONObject =
        request(method, url, body?.toString()?.toByteArray()) {
            try {
                JSONObject(it.inputStream.readText())
            } catch (e: JSONException) {
                throw IOException("Google Drive sent an unreadable answer", e)
            }
        }

    private suspend fun <T> request(
        method: String,
        url: String,
        body: ByteArray? = null,
        headers: Map<String, String> = emptyMap(),
        read: suspend (HttpURLConnection) -> T,
    ): T =
        withConnection(method, url, headers) { connection ->
            if (body != null) {
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                connection.outputStream.use { it.write(body) }
            }
            connection.requireSuccess()
            read(connection)
        }

    private suspend fun <T> withConnection(
        method: String,
        url: String,
        headers: Map<String, String>,
        block: suspend (HttpURLConnection) -> T,
    ): T =
        withContext(Dispatchers.IO) {
            val connection = URL(url).openConnection() as HttpURLConnection
            try {
                connection.requestMethod = method
                connection.connectTimeout = TIMEOUT_MILLIS
                connection.readTimeout = TIMEOUT_MILLIS
                connection.setRequestProperty("Authorization", "Bearer $accessToken")
                headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
                block(connection)
            } finally {
                connection.disconnect()
            }
        }

    companion object {
        const val GOOGLE_APIS = "https://www.googleapis.com"
    }
}

private fun HttpURLConnection.requireSuccess() {
    val status = responseCode
    if (status in 200..299) return
    val text = errorStream?.readText().orEmpty()
    val error = runCatching { JSONObject(text).getJSONObject("error") }.getOrNull()
    val reason = error?.optJSONArray("errors")?.optJSONObject(0)?.optString("reason")
    throw DriveHttpException(status, reason, error?.optString("message").orEmpty())
}

private fun JSONObject.toDriveBackup(): DriveBackup {
    val properties = optJSONObject("appProperties") ?: JSONObject()
    fun property(name: String) = properties.optString(name).ifEmpty { null }
    return DriveBackup(
        id = getString("id"),
        name = optString("name"),
        createdAt = parseDriveTime(optString("createdTime")),
        size = optString("size").toLongOrNull() ?: 0,
        md5 = optString("md5Checksum").ifEmpty { null },
        installation = property("installation"),
        device = property("device"),
        notes = property("notes")?.toIntOrNull(),
        missingAttachments = property("missingAttachments")?.toIntOrNull() ?: 0,
    )
}

/** java.time needs API 26. */
private fun parseDriveTime(time: String): Long =
    try {
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSX", Locale.ROOT).parse(time)?.time ?: 0
    } catch (_: ParseException) {
        0
    }

private fun InputStream.readText(): String = bufferedReader().use { it.readText() }

/** Blocking transfers do not notice a cancelled coroutine themselves. */
private suspend fun InputStream.copyToCancellable(
    output: OutputStream,
    onProgress: (bytes: Long) -> Unit = {},
) {
    val buffer = ByteArray(TRANSFER_BUFFER_SIZE)
    var copied = 0L
    while (true) {
        currentCoroutineContext().ensureActive()
        val read = read(buffer)
        if (read < 0) return
        output.write(buffer, 0, read)
        copied += read
        onProgress(copied)
    }
}

internal fun File.md5(): String {
    val digest = MessageDigest.getInstance("MD5")
    inputStream().use { input ->
        val buffer = ByteArray(TRANSFER_BUFFER_SIZE)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}
