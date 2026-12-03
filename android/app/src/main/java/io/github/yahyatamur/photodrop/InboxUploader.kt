package io.github.yahyatamur.photodrop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.SecureRandom

class UploadException(message: String) : IOException(message)

/**
 * Uploads photos as assets of the `inbox` release in the private inbox repository.
 *
 * Protocol (the Claude plugin relies on it):
 *   1. upload <id>.pending   tiny marker: "an upload is in progress"
 *   2. upload <id>.jpg
 *   3. delete the marker
 */
class InboxUploader(private val settings: InboxSettings) {
    private val apiBase = settings.apiOverride.ifBlank { "https://api.github.com" }.trimEnd('/')
    private val uploadsBase = settings.apiOverride.ifBlank { "https://uploads.github.com" }.trimEnd('/')
    private var releaseId: Long? = null

    suspend fun sendPhoto(jpeg: ByteArray): String = withContext(Dispatchers.IO) {
        val id = randomName()
        val release = releaseId()
        val marker = upload(release, "$id.pending", byteArrayOf('1'.code.toByte()), "application/octet-stream")
        try {
            upload(release, "$id.jpg", jpeg, "image/jpeg")
        } finally {
            runCatching { request("DELETE", "$apiBase/repos/${settings.repo}/releases/assets/$marker") }
        }
        "$id.jpg"
    }

    private fun releaseId(): Long = releaseId ?: run {
        val tag = URLEncoder.encode(settings.tag, "UTF-8")
        JSONObject(request("GET", "$apiBase/repos/${settings.repo}/releases/tags/$tag")).getLong("id")
            .also { releaseId = it }
    }

    private fun upload(release: Long, name: String, body: ByteArray, type: String): Long {
        val q = URLEncoder.encode(name, "UTF-8")
        val url = "$uploadsBase/repos/${settings.repo}/releases/$release/assets?name=$q"
        return JSONObject(request("POST", url, body, type)).getLong("id")
    }

    private fun request(method: String, url: String, body: ByteArray? = null, type: String? = null): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = 15_000
            conn.readTimeout = 60_000
            conn.setRequestProperty("Authorization", "Bearer ${settings.token}")
            conn.setRequestProperty("Accept", "application/vnd.github+json")
            conn.setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            conn.setRequestProperty("User-Agent", "photo-drop-android")
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", type ?: "application/octet-stream")
                conn.setFixedLengthStreamingMode(body.size)
                conn.outputStream.use { it.write(body) }
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                throw UploadException(
                    when (code) {
                        401 -> "GitHub rejected the token"
                        403 -> "The token can't upload to ${settings.repo}"
                        404 -> "Inbox not found. Check the repository name"
                        else -> "GitHub error $code"
                    }
                )
            }
            return conn.inputStream.use { it.readBytes().decodeToString() }
        } catch (e: UploadException) {
            throw e
        } catch (e: IOException) {
            throw UploadException("No connection")
        } finally {
            conn.disconnect()
        }
    }

    private fun randomName(): String {
        val b = ByteArray(8).also { SecureRandom().nextBytes(it) }
        return b.joinToString("") { "%02x".format(it) }
    }
}
