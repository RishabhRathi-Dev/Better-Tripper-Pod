package dev.bettertripperpod.maps

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Icon
import androidx.core.graphics.createBitmap
import java.nio.ByteBuffer
import java.security.MessageDigest

internal data class MapsBitmapObservation(
    val thumbnail: Bitmap,
    val fingerprint: String,
    val width: Int,
    val height: Int,
)

internal object MapsBitmapProbe {
    private const val MAX_EDGE = 512
    private const val MAX_PIXELS = 128 * 1024
    private const val MAX_BYTES = 1024 * 1024
    private const val THUMBNAIL_EDGE = 64

    fun inspect(context: Context, icon: Icon?): MapsBitmapObservation? {
        // These two types carry in-memory bitmaps. URI and resource icons are excluded.
        if (icon == null || (icon.type != Icon.TYPE_BITMAP && icon.type != Icon.TYPE_ADAPTIVE_BITMAP)) return null
        return try {
            val source = when (val drawable = icon.loadDrawable(context)) {
                is BitmapDrawable -> drawable.bitmap
                is AdaptiveIconDrawable -> (drawable.foreground as? BitmapDrawable)?.bitmap
                else -> null
            } ?: return null
            if (source.isRecycled) return null
            val width = source.width
            val height = source.height
            if (width !in 1..MAX_EDGE || height !in 1..MAX_EDGE || width * height > MAX_PIXELS ||
                source.allocationByteCount !in 1..MAX_BYTES
            ) return null

            val pixels = if (source.config == Bitmap.Config.HARDWARE) {
                source.copy(Bitmap.Config.ARGB_8888, false) ?: return null
            } else {
                source
            }
            val longestEdge = maxOf(width, height)
            val thumbnailWidth = maxOf(1, (width * THUMBNAIL_EDGE + longestEdge / 2) / longestEdge)
            val thumbnailHeight = maxOf(1, (height * THUMBNAIL_EDGE + longestEdge / 2) / longestEdge)
            val thumbnail = createBitmap(thumbnailWidth, thumbnailHeight, Bitmap.Config.ARGB_8888)
            val destination = Rect(0, 0, thumbnailWidth, thumbnailHeight)
            Canvas(thumbnail).drawBitmap(pixels, null, destination, Paint(Paint.FILTER_BITMAP_FLAG))
            MapsBitmapObservation(thumbnail, fingerprint(thumbnail), width, height)
        } catch (_: RuntimeException) {
            null
        }
    }

    private fun fingerprint(thumbnail: Bitmap): String {
        // Hash normalized dimensions and sRGB ARGB pixels in big-endian order.
        val width = thumbnail.width
        val height = thumbnail.height
        val pixels = IntArray(width * height)
        thumbnail.getPixels(pixels, 0, width, 0, 0, width, height)
        val bytes = ByteBuffer.allocate((pixels.size + 2) * Int.SIZE_BYTES)
        bytes.putInt(width).putInt(height)
        for (pixel in pixels) bytes.putInt(pixel)
        return MessageDigest.getInstance("SHA-256").digest(bytes.array()).toHexString()
    }
}
