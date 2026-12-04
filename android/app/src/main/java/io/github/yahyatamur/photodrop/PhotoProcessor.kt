package io.github.yahyatamur.photodrop

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Rect
import android.net.Uri
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Turns a camera capture or a picked file into a clean JPEG.
 *
 * Steps: decode (at a reduced size when possible) → apply rotation to the pixels →
 * crop → downscale to maxEdge on the long side (null: keep full size) → draw into a fresh
 * bitmap → JPEG.
 * Bitmap.compress writes no EXIF/XMP/ICC/thumbnail, so nothing from the original file
 * (GPS, camera model, timestamps, …) survives.
 */
object PhotoProcessor {
    const val DEFAULT_MAX_EDGE = 1600
    private const val QUALITY = 85
    private const val THUMB_EDGE = 220

    /** A JPEG straight from CameraX. [rotationDegrees] and [crop] come from the ImageProxy. */
    fun fromCameraJpeg(jpeg: ByteArray, rotationDegrees: Int, crop: Rect?, maxEdge: Int?): ByteArray {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        val fullW = bounds.outWidth
        val fullH = bounds.outHeight
        require(fullW > 0 && fullH > 0) { "camera returned an unreadable image" }

        val area = crop?.takeIf { !it.isEmpty && it.right <= fullW && it.bottom <= fullH }
            ?: Rect(0, 0, fullW, fullH)
        val sample = sampleSize(max(area.width(), area.height()), maxEdge)

        // BitmapFactory ignores EXIF orientation, so rotation is applied exactly once, below.
        val decoded = BitmapFactory.decodeByteArray(
            jpeg, 0, jpeg.size,
            BitmapFactory.Options().apply { inSampleSize = sample },
        ) ?: error("could not decode the camera image")

        val sx = decoded.width.toFloat() / fullW
        val sy = decoded.height.toFloat() / fullH
        val x = (area.left * sx).roundToInt().coerceIn(0, decoded.width - 1)
        val y = (area.top * sy).roundToInt().coerceIn(0, decoded.height - 1)
        val w = (area.width() * sx).roundToInt().coerceIn(1, decoded.width - x)
        val h = (area.height() * sy).roundToInt().coerceIn(1, decoded.height - y)

        val scale = scaleFor(max(w, h), maxEdge)
        val m = Matrix().apply {
            postScale(scale, scale)
            postRotate(rotationDegrees.toFloat())
        }
        val out = Bitmap.createBitmap(decoded, x, y, w, h, m, true)
        if (out !== decoded) decoded.recycle()
        return encode(out)
    }

    /** An image picked from files or shared into the app. ImageDecoder applies EXIF rotation itself. */
    fun fromUri(resolver: ContentResolver, uri: Uri, maxEdge: Int?): ByteArray {
        val source = ImageDecoder.createSource(resolver, uri)
        val decoded = ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetSampleSize(sampleSize(max(info.size.width, info.size.height), maxEdge))
        }
        val scale = scaleFor(max(decoded.width, decoded.height), maxEdge)
        val m = Matrix().apply { postScale(scale, scale) }
        val out = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true)
        if (out !== decoded) decoded.recycle()
        return encode(out)
    }

    /** The largest power-of-two decode reduction that still leaves at least [maxEdge] pixels. */
    private fun sampleSize(longEdge: Int, maxEdge: Int?): Int {
        var sample = 1
        if (maxEdge != null) while (longEdge / (sample * 2) >= maxEdge) sample *= 2
        return sample
    }

    private fun scaleFor(longEdge: Int, maxEdge: Int?) =
        if (maxEdge == null) 1f else min(1f, maxEdge.toFloat() / longEdge)

    fun thumbnail(jpeg: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        var sample = 1
        while (min(bounds.outWidth, bounds.outHeight) / (sample * 2) >= THUMB_EDGE) sample *= 2
        return BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    private fun encode(bitmap: Bitmap): ByteArray {
        // Copy into a brand-new ARGB bitmap: no colour space / gainmap / metadata carried along.
        val clean = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
        android.graphics.Canvas(clean).drawBitmap(bitmap, 0f, 0f, null)
        bitmap.recycle()
        val bytes = ByteArrayOutputStream().use { out ->
            clean.compress(Bitmap.CompressFormat.JPEG, QUALITY, out)
            out.toByteArray()
        }
        clean.recycle()
        return bytes
    }
}
