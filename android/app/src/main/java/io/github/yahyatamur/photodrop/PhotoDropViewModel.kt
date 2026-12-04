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
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

enum class PhotoState { Processing, Ready, Uploading, Sent, Failed }

/**
 * A photo in the strip. Photos waiting to be sent have no [assetId]; photos in the inbox
 * ([PhotoState.Sent], the green check) have one, and leave the strip when they leave the inbox.
 */
data class PhotoItem(
    val id: String,
    val file: File,
    val thumb: ImageBitmap? = null,
    val state: PhotoState = PhotoState.Processing,
    val assetId: Long? = null,
    /** When this app uploaded it (0 for photos found in the inbox). */
    val sentAt: Long = 0,
    /** Seen in an inbox listing at least once. */
    val listed: Boolean = false,
) {
    val inInbox get() = assetId != null
}

/** Asked when the user comes back from sharing: clear every shared photo (sent ones from the inbox too), or keep them. */
data class KeepPrompt(val ids: List<String>)

class PhotoDropViewModel(app: Application) : AndroidViewModel(app) {
    private val dir = File(app.cacheDir, "photos")
    val settingsStore = SettingsStore(app)

    val photos = mutableStateListOf<PhotoItem>()
    var status by mutableStateOf<String?>(null)
        private set
    var sending by mutableStateOf(false)
        private set
    private var statusJob: Job? = null
    private val processing = Mutex()

    /** The photo shown in place of the camera, or null for the camera. */
    var reviewId by mutableStateOf<String?>(null)
        private set

    /** Photos marked for deletion. Delete mode is on while this isn't empty. */
    val deleteMarks = mutableStateListOf<String>()
    val deleting get() = deleteMarks.isNotEmpty()

    var keepPrompt by mutableStateOf<KeepPrompt?>(null)
        private set

    /** Photos handed to the share target; the keep prompt appears once the user is back. */
    private var sharedIds: List<String>? = null

    private var client: InboxClient? = null
    private var pollJob: Job? = null
    /** Names of photos this app is uploading right now, so the poll doesn't mistake them for new ones. */
    private val uploadingNames = mutableSetOf<String>()
    /** Inbox photos being deleted from the app, so the poll doesn't bring them back meanwhile. */
    private val deletingAssets = mutableSetOf<Long>()

    init {
        // Stripped copies only live while the app runs.
        dir.deleteRecursively()
        dir.mkdirs()
    }

    val hasReadyPhotos get() = photos.any { it.state != PhotoState.Processing }
    val hasUnsentPhotos get() = photos.any { it.state == PhotoState.Ready || it.state == PhotoState.Failed }

    fun addCameraCapture(jpeg: ByteArray, rotationDegrees: Int, crop: Rect?) =
        addPhoto { maxEdge -> PhotoProcessor.fromCameraJpeg(jpeg, rotationDegrees, crop, maxEdge) }

    fun addUris(uris: List<Uri>) {
        val resolver = getApplication<Application>().contentResolver
        uris.forEach { uri -> addPhoto { maxEdge -> PhotoProcessor.fromUri(resolver, uri, maxEdge) } }
    }

    private fun addPhoto(process: (maxEdge: Int?) -> ByteArray) {
        val id = UUID.randomUUID().toString()
        photos += PhotoItem(id, File(dir, "$id.jpg"))
        val maxEdge = settingsStore.maxEdge
        viewModelScope.launch {
            try {
                // One photo at a time: a full-size photo takes a lot of memory while it's processed.
                val thumb = processing.withLock {
                    withContext(Dispatchers.Default) {
                        val jpeg = process(maxEdge)
                        File(dir, "$id.jpg").writeBytes(jpeg)
                        PhotoProcessor.thumbnail(jpeg)?.asImageBitmap()
                    }
                }
                update(id) { it.copy(thumb = thumb, state = PhotoState.Ready) }
            } catch (e: OutOfMemoryError) {
                photos.removeAll { it.id == id }
                showStatus("That image is too large to keep at full size")
            } catch (e: Exception) {
                photos.removeAll { it.id == id }
                showStatus("Couldn't read that image")
            }
        }
    }

    fun review(id: String?) {
        reviewId = id
    }

    fun toggleMark(id: String) {
        if (!deleteMarks.remove(id)) deleteMarks += id
    }

    fun clearMarks() = deleteMarks.clear()

    fun deleteMarked() = delete(deleteMarks.toList())

    /**
     * Deletes photos: from the app, and photos in the inbox from the inbox too. If deleting
     * from the inbox fails, the next poll brings the photo back.
     */
    fun delete(ids: Collection<String>) {
        val assets = photos.filter { it.id in ids }.mapNotNull { it.assetId }
        removeLocal(ids)
        if (assets.isEmpty()) return
        val c = client() ?: return
        deletingAssets += assets
        viewModelScope.launch {
            var error: String? = null
            for (a in assets) {
                try {
                    c.delete(a)
                } catch (e: Exception) {
                    error = e.message ?: "Delete failed"
                }
            }
            deletingAssets -= assets.toSet()
            error?.let { showStatus("Couldn't delete from the inbox: $it") }
        }
    }

    /** Removes photos and their stripped copies from the app only. A reviewed photo that goes is replaced by its neighbour. */
    private fun removeLocal(ids: Collection<String>) {
        val gone = ids.toSet()
        reviewId?.let { current ->
            if (current in gone) {
                val i = photos.indexOfFirst { it.id == current }
                reviewId = photos.drop(i + 1).firstOrNull { it.id !in gone }?.id
                    ?: photos.take(maxOf(i, 0)).lastOrNull { it.id !in gone }?.id
            }
        }
        photos.filter { it.id in gone }.forEach { it.file.delete() }
        photos.removeAll { it.id in gone }
        deleteMarks.removeAll { it in gone }
    }

    fun answerKeepPrompt(keep: Boolean) {
        val prompt = keepPrompt ?: return
        keepPrompt = null
        if (!keep) delete(prompt.ids)
    }

    /** The share intent couldn't be started, so there is nothing to ask about. */
    fun shareFailed() {
        sharedIds = null
    }

    /** Called when the app comes back to the foreground. */
    fun onResume() {
        val ids = sharedIds ?: return
        sharedIds = null
        val left = ids.filter { id -> photos.any { it.id == id } }
        if (left.isNotEmpty()) keepPrompt = KeepPrompt(left)
    }

    /** Keeps the strip in step with the inbox while the app is on screen. */
    fun startPolling() {
        if (pollJob?.isActive == true) return
        pollJob = viewModelScope.launch {
            while (isActive) {
                runCatching { syncInbox() }
                delay(POLL_MILLIS)
            }
        }
    }

    fun stopPolling() {
        pollJob?.cancel()
        pollJob = null
    }

    private fun client(): InboxClient? {
        val settings = settingsStore.load()
        if (!settings.isComplete) return null
        return client?.takeIf { it.settings == settings } ?: InboxClient(settings).also { client = it }
    }

    /**
     * Adds photos that are in the inbox but not in the app (sent from elsewhere, or before the
     * app restarted) and removes photos that left the inbox (Claude fetched them, or they
     * were deleted elsewhere).
     */
    private suspend fun syncInbox() {
        val c = client() ?: return
        val listing = c.list()
        if (c !== client) return // settings changed meanwhile
        val listed = listing.map { it.assetId }.toSet()
        val now = System.currentTimeMillis()
        photos.replaceAll { if (it.assetId in listed && !it.listed) it.copy(listed = true) else it }
        // A just-uploaded photo may not be listed yet, so it only counts as gone once it was
        // listed, or a minute after the upload.
        val gone = photos.filter { p ->
            val a = p.assetId ?: return@filter false
            a !in listed && a !in deletingAssets && (p.listed || now - p.sentAt > 60_000)
        }
        if (gone.isNotEmpty()) removeLocal(gone.map { it.id })
        for (photo in listing) {
            if (photo.name in uploadingNames || photo.assetId in deletingAssets) continue
            if (photos.any { it.assetId == photo.assetId }) continue
            addFromInbox(c, photo)
        }
    }

    private fun addFromInbox(c: InboxClient, photo: InboxPhoto) {
        val id = UUID.randomUUID().toString()
        val file = File(dir, "$id.jpg")
        photos += PhotoItem(id, file, assetId = photo.assetId, listed = true)
        viewModelScope.launch {
            try {
                val thumb = withContext(Dispatchers.IO) {
                    val jpeg = c.download(photo.assetId)
                    file.writeBytes(jpeg)
                    PhotoProcessor.thumbnail(jpeg)?.asImageBitmap()
                }
                update(id) { it.copy(thumb = thumb, state = PhotoState.Sent) }
            } catch (e: Exception) {
                removeLocal(listOf(id)) // the next poll tries again
            }
        }
    }

    /**
     * Uploads the photos waiting to be sent. Each one gets the green check once GitHub has
     * stored exactly its bytes; it stays in the app until it leaves the inbox.
     * Returns false when settings are missing, so the UI can open them.
     */
    fun send(): Boolean {
        val c = client() ?: return false
        val pending = photos.filter { it.state == PhotoState.Ready || it.state == PhotoState.Failed }
        if (pending.isEmpty() || sending) return true
        sending = true
        statusJob?.cancel()
        status = if (pending.size == 1) "Uploading 1 photo…" else "Uploading ${pending.size} photos…"
        viewModelScope.launch {
            var error: String? = null
            // Every queued photo shows the spinner until its own upload finishes.
            pending.forEach { p -> update(p.id) { it.copy(state = PhotoState.Uploading) } }
            for (p in pending) {
                if (photos.none { it.id == p.id }) continue // removed meanwhile
                val name = InboxClient.randomName()
                uploadingNames += name
                try {
                    val bytes = withContext(Dispatchers.IO) { p.file.readBytes() }
                    val assetId = c.sendPhoto(name, bytes)
                    if (photos.none { it.id == p.id }) {
                        runCatching { c.delete(assetId) } // deleted while it was uploading
                    } else {
                        update(p.id) {
                            it.copy(state = PhotoState.Sent, assetId = assetId, sentAt = System.currentTimeMillis())
                        }
                    }
                } catch (e: Exception) {
                    update(p.id) { it.copy(state = PhotoState.Failed) }
                    error = e.message ?: "Upload failed"
                    break
                } finally {
                    uploadingNames -= name
                }
            }
            photos.replaceAll { if (it.state == PhotoState.Uploading) it.copy(state = PhotoState.Ready) else it }
            sending = false
            if (error != null) {
                showStatus("Upload failed: $error")
            } else {
                statusJob?.cancel()
                status = null
            }
        }
        return true
    }

    /** An intent that hands the stripped photos to the Claude app (or the share sheet if it isn't installed). */
    fun shareIntent(context: Context): Intent? {
        val shared = photos.filter { it.state != PhotoState.Processing && it.file.exists() }
        val files = shared.map { it.file }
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
        sharedIds = shared.map { it.id }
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
        const val POLL_MILLIS = 5_000L
    }
}
