package io.github.yahyatamur.photodrop

import android.app.Application
import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

enum class PhotoState { Processing, Ready, Uploading, Sent, Failed }

data class PhotoItem(
    val id: String,
    val file: File,
    val thumb: ImageBitmap? = null,
    val state: PhotoState = PhotoState.Processing,
)

class PhotoDropViewModel(app: Application) : AndroidViewModel(app) {
    private val dir = File(app.cacheDir, "photos")
    val settingsStore = SettingsStore(app)

    val photos = mutableStateListOf<PhotoItem>()
    var status by mutableStateOf<String?>(null)
        private set
    var sending by mutableStateOf(false)
        private set
    private var statusJob: Job? = null

    init {
        // Stripped copies only live while the app runs.
        dir.deleteRecursively()
        dir.mkdirs()
    }

    val hasReadyPhotos get() = photos.any { it.state != PhotoState.Processing }

    fun addCameraCapture(jpeg: ByteArray, rotationDegrees: Int, crop: Rect?) =
        addPhoto { PhotoProcessor.fromCameraJpeg(jpeg, rotationDegrees, crop) }

    fun addUris(uris: List<Uri>) {
        val resolver = getApplication<Application>().contentResolver
        uris.forEach { uri -> addPhoto { PhotoProcessor.fromUri(resolver, uri) } }
    }

    private fun addPhoto(process: () -> ByteArray) {
        val id = UUID.randomUUID().toString()
        photos += PhotoItem(id, File(dir, "$id.jpg"))
        viewModelScope.launch {
            try {
                val thumb = withContext(Dispatchers.Default) {
                    val jpeg = process()
                    File(dir, "$id.jpg").writeBytes(jpeg)
                    PhotoProcessor.thumbnail(jpeg)?.asImageBitmap()
                }
                update(id) { it.copy(thumb = thumb, state = PhotoState.Ready) }
            } catch (e: Exception) {
                photos.removeAll { it.id == id }
                showStatus("Couldn't read that image")
            }
        }
    }

    fun remove(id: String) {
        photos.firstOrNull { it.id == id }?.file?.delete()
        photos.removeAll { it.id == id }
    }

    /** Removes every photo that has been sent, and its stripped copy. */
    fun clearSent() {
        photos.filter { it.state == PhotoState.Sent }.forEach { it.file.delete() }
        photos.removeAll { it.state == PhotoState.Sent }
    }

    /** Returns false when settings are missing, so the UI can open them. */
    fun send(): Boolean {
        val settings = settingsStore.load()
        if (!settings.isComplete) return false
        val pending = photos.filter { it.state == PhotoState.Ready || it.state == PhotoState.Failed }
        if (pending.isEmpty() || sending) return true
        sending = true
        statusJob?.cancel()
        status = if (pending.size == 1) "Uploading 1 photo…" else "Uploading ${pending.size} photos…"
        viewModelScope.launch {
            val uploader = InboxUploader(settings)
            var error: String? = null
            // Every queued photo shows the spinner until its own upload finishes.
            pending.forEach { p -> update(p.id) { it.copy(state = PhotoState.Uploading) } }
            for (p in pending) {
                if (photos.none { it.id == p.id }) continue // removed meanwhile
                try {
                    val bytes = withContext(Dispatchers.IO) { p.file.readBytes() }
                    uploader.sendPhoto(bytes)
                    update(p.id) { it.copy(state = PhotoState.Sent) }
                } catch (e: Exception) {
                    update(p.id) { it.copy(state = PhotoState.Failed) }
                    error = e.message ?: "Upload failed"
                    break
                }
            }
            photos.replaceAll { if (it.state == PhotoState.Uploading) it.copy(state = PhotoState.Ready) else it }
            sending = false
            showStatus(error?.let { "Upload failed: $it" } ?: "Upload complete")
        }
        return true
    }

    /** An intent that hands the stripped photos to the Claude app (or the share sheet if it isn't installed). */
    fun shareIntent(context: Context): Intent? {
        val files = photos.filter { it.state != PhotoState.Processing && it.file.exists() }.map { it.file }
        if (files.isEmpty()) return null
        val authority = "${context.packageName}.files"
        val uris = ArrayList(files.map { FileProvider.getUriForFile(context, authority, it) })
        val send = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        }.apply {
            type = "image/jpeg"
            clipData = ClipData.newRawUri(null, uris[0]).also { c -> uris.drop(1).forEach { c.addItem(ClipData.Item(it)) } }
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val direct = Intent(send).setPackage(CLAUDE_PACKAGE)
        return if (context.packageManager.queryIntentActivities(direct, 0).isNotEmpty()) direct
        else Intent.createChooser(send, null).putExtra(
            Intent.EXTRA_EXCLUDE_COMPONENTS,
            arrayOf(ComponentName(context, MainActivity::class.java)),
        )
    }

    fun showStatus(text: String) {
        statusJob?.cancel()
        status = text
        statusJob = viewModelScope.launch {
            delay(3000)
            status = null
        }
    }

    private fun update(id: String, f: (PhotoItem) -> PhotoItem) {
        val i = photos.indexOfFirst { it.id == id }
        if (i >= 0) photos[i] = f(photos[i])
    }

    companion object {
        const val CLAUDE_PACKAGE = "com.anthropic.claude"
    }
}
