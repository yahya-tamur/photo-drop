package io.github.yahyatamur.photodrop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant

class UploadException(message: String) : IOException(message)

/** A photo in the inbox: one asset of the `inbox` release. */
data class InboxPhoto(val assetId: Long, val name: String, val createdAt: Long)

/**
 * Talks to the `inbox` release in the private inbox repository: uploads, lists, downloads
 * and deletes photos.
 *
 * Upload protocol (the Claude plugin relies on it):
 *   1. upload <id>.pending   tiny marker: "an upload is in progress"
 *   2. upload <id>.jpg
 *   3. delete the marker
 */
class InboxClient(val settings: InboxSettings) {
    private val apiBase = settings.apiOverride.ifBlank { "https://api.github.com" }.trimEnd('/')
    private val uploadsBase = settings.apiOverride.ifBlank { "https://uploads.github.com" }.trimEnd('/')
    private var releaseId: Long? = null
    private var listEtag: String? = null
    private var lastListing: List<InboxPhoto> = emptyList()

    /**
     * Uploads [jpeg] as [name] and checks that GitHub stored exactly these bytes (size and
     * SHA-256 digest). Returns the asset id.
     */
    suspend fun sendPhoto(name: String, jpeg: ByteArray): Long = withContext(Dispatchers.IO) {
        val stem = name.removeSuffix(".jpg")
        val release = releaseId()
        val marker = upload(release, "$stem.pending", byteArrayOf('1'.code.toByte()), "application/octet-stream")
        try {
            val asset = upload(release, name, jpeg, "image/jpeg")
            val id = asset.getLong("id")
            if (!matches(asset, jpeg)) {
                runCatching { deleteAsset(id) }
                throw UploadException("GitHub stored a different file")
            }
            id
        } finally {
            runCatching { deleteAsset(marker.getLong("id")) }
        }
    }

    /** Photos in the inbox, oldest first. Uses the last ETag, so an unchanged inbox costs no rate limit. */
    suspend fun list(): List<InboxPhoto> = withContext(Dispatchers.IO) {
        val release = releaseId()
        val url = "$apiBase/repos/${settings.repo}/releases/$release/assets?per_page=100"
        val (code, body, etag) = call("GET", url, ifNoneMatch = listEtag)
        if (code == HttpURLConnection.HTTP_NOT_MODIFIED) return@withContext lastListing
        val arr = JSONArray(body)
        lastListing = (0 until arr.length()).map { arr.getJSONObject(it) }
            .filter { it.getString("name").endsWith(".jpg") && it.optString("state", "uploaded") == "uploaded" }
            .map { InboxPhoto(it.getLong("id"), it.getString("name"), parseTime(it.getString("created_at"))) }
            .sortedBy { it.createdAt }
        listEtag = etag
        lastListing
    }

    /**
     * Downloads a photo's bytes. GitHub answers with a redirect to a pre-signed storage URL
     * that refuses an Authorization header, so the redirect is followed by hand without it.
     */
    suspend fun download(assetId: Long): ByteArray = withContext(Dispatchers.IO) {
        val url = "$apiBase/repos/${settings.repo}/releases/assets/$assetId"
        val conn = open("GET", url, accept = "application/octet-stream")
        try {
            conn.instanceFollowRedirects = false
            val code = conn.responseCode
            when {
                code in 300..399 -> {
                    val location = conn.getHeaderField("Location") ?: throw UploadException("GitHub error $code")
                    val next = URL(URL(url), location).openConnection() as HttpURLConnection
                    try {
                        next.connectTimeout = 15_000
                        next.readTimeout = 60_000
                        if (next.responseCode !in 200..299) throw UploadException("GitHub error ${next.responseCode}")
                        next.inputStream.use { it.readBytes() }
                    } finally {
                        next.disconnect()
                    }
                }
                code in 200..299 -> conn.inputStream.use { it.readBytes() }
                else -> throw error(code)
            }
        } catch (e: UploadException) {
            throw e
        } catch (e: IOException) {
            throw UploadException("No connection")
        } finally {
            conn.disconnect()
        }
    }

    /** Deletes a photo from the inbox. One that is already gone counts as deleted. */
    suspend fun delete(assetId: Long) = withContext(Dispatchers.IO) { deleteAsset(assetId) }

    private fun deleteAsset(assetId: Long) {
        val (code, _, _) = call("DELETE", "$apiBase/repos/${settings.repo}/releases/assets/$assetId", allow404 = true)
        if (code == 404) return
    }

    private fun releaseId(): Long = releaseId ?: run {
        val tag = URLEncoder.encode(settings.tag, "UTF-8")
        JSONObject(call("GET", "$apiBase/repos/${settings.repo}/releases/tags/$tag").second).getLong("id")
            .also { releaseId = it }
    }

    private fun upload(release: Long, name: String, body: ByteArray, type: String): JSONObject {
        val q = URLEncoder.encode(name, "UTF-8")
        val url = "$uploadsBase/repos/${settings.repo}/releases/$release/assets?name=$q"
        return JSONObject(call("POST", url, body, type).second)
    }

    private fun open(method: String, url: String, accept: String = "application/vnd.github+json"): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15_000
            readTimeout = 60_000
            setRequestProperty("Authorization", "Bearer ${settings.token}")
            setRequestProperty("Accept", accept)
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("User-Agent", "photo-drop-android")
        }

    /** Returns (status, body, ETag). Throws [UploadException] for errors. */
    private fun call(
        method: String, url: String, body: ByteArray? = null, type: String? = null,
        ifNoneMatch: String? = null, allow404: Boolean = false,
    ): Triple<Int, String, String?> {
        val conn = open(method, url)
        try {
            if (ifNoneMatch != null) conn.setRequestProperty("If-None-Match", ifNoneMatch)
            if (body != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", type ?: "application/octet-stream")
                conn.setFixedLengthStreamingMode(body.size)
                conn.outputStream.use { it.write(body) }
            }
            val code = conn.responseCode
            if (code == HttpURLConnection.HTTP_NOT_MODIFIED || (allow404 && code == 404)) {
                return Triple(code, "", conn.getHeaderField("ETag"))
            }
            if (code !in 200..299) throw error(code)
            val text = conn.inputStream.use { it.readBytes().decodeToString() }
            return Triple(code, text, conn.getHeaderField("ETag"))
        } catch (e: UploadException) {
            throw e
        } catch (e: IOException) {
            throw UploadException("No connection")
        } finally {
            conn.disconnect()
        }
    }

    private fun error(code: Int) = UploadException(
        when (code) {
            401 -> "GitHub rejected the token"
            403 -> "The token can't change ${settings.repo}"
            404 -> "Inbox not found. Check the repository name"
            else -> "GitHub error $code"
        }
    )

    companion object {
        fun randomName(): String {
            val b = ByteArray(8).also { SecureRandom().nextBytes(it) }
            return b.joinToString("") { "%02x".format(it) } + ".jpg"
        }

        /** True when the asset GitHub reports has [jpeg]'s size and, if it reports one, its SHA-256 digest. */
        fun matches(asset: JSONObject, jpeg: ByteArray): Boolean {
            if (asset.optLong("size", -1) != jpeg.size.toLong()) return false
            val digest = asset.optString("digest", "")
            if (!digest.startsWith("sha256:")) return true
            val local = MessageDigest.getInstance("SHA-256").digest(jpeg).joinToString("") { "%02x".format(it) }
            return digest.removePrefix("sha256:").equals(local, ignoreCase = true)
        }

        private fun parseTime(s: String): Long = runCatching { Instant.parse(s).toEpochMilli() }.getOrDefault(0L)
    }
}
