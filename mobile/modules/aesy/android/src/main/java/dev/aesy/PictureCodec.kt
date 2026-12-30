package dev.aesy

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import java.io.ByteArrayOutputStream
import java.io.ByteArrayInputStream

data class EncodedPicture(val key: String, val bytes: ByteArray)

object PictureCodec {
    fun encode(source: Bitmap, maxSide: Int): EncodedPicture? {
        if (source.width <= 0 || source.height <= 0 || maxSide <= 0) return null
        val scale = minOf(1.0, maxSide.toDouble() / maxOf(source.width, source.height))
        val width = (source.width * scale).toInt().coerceAtLeast(1)
        val height = (source.height * scale).toInt().coerceAtLeast(1)
        val bitmap = if (width == source.width && height == source.height) source else Bitmap.createScaledBitmap(source, width, height, true)
        val hasAlpha = bitmap.hasAlpha()
        try {
            if (hasAlpha) {
                val output = ByteArrayOutputStream()
                if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)) return null
                val bytes = output.toByteArray()
                // La que no entra con transparencia va igual, sobre negro.
                if (fitsWire(bytes)) return EncodedPicture(PictureMemory.keyOf(bytes), bytes)
            }
            for (quality in listOf(82, 74, 66, 58, 50)) {
                val output = ByteArrayOutputStream()
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, quality, output)) return null
                val bytes = output.toByteArray()
                if (fitsWire(bytes)) return EncodedPicture(PictureMemory.keyOf(bytes), bytes)
            }
            return null
        } finally {
            if (bitmap !== source) bitmap.recycle()
        }
    }

    @Suppress("DEPRECATION")
    fun drawable(drawable: Drawable, maxSide: Int): Bitmap? {
        // Un lienzo en memoria no puede dibujar las que viven en la GPU.
        (drawable as? BitmapDrawable)?.bitmap?.takeIf { it.config == Bitmap.Config.HARDWARE }?.let { return it.copy(Bitmap.Config.ARGB_8888, false) }
        val width = drawable.intrinsicWidth.takeIf { it > 0 } ?: maxSide
        val height = drawable.intrinsicHeight.takeIf { it > 0 } ?: maxSide
        val scale = minOf(1.0, maxSide.toDouble() / maxOf(width, height))
        val bitmap = Bitmap.createBitmap((width * scale).toInt().coerceAtLeast(1), (height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, canvas.width, canvas.height)
        drawable.draw(canvas)
        if (drawable.opacity == PixelFormat.OPAQUE) bitmap.setHasAlpha(false)
        return bitmap
    }

    fun readContentBitmap(resolver: ContentResolver, uri: Uri, maxSide: Int): Bitmap? {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return null
        val raw = try {
            resolver.openInputStream(uri)?.use { stream ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val count = stream.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > MAX_URI_BYTES) return null
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
        } catch (_: Exception) { null } ?: return null
        return decode(raw, maxSide)
    }

    /** Nunca arma en memoria mucho más que `maxSide`, diga lo que diga la imagen. */
    fun decode(raw: ByteArray, maxSide: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeStream(ByteArrayInputStream(raw), null, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (maxOf(bounds.outWidth / sample, bounds.outHeight / sample) > maxSide) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample.coerceAtMost(64) }
        return BitmapFactory.decodeStream(ByteArrayInputStream(raw), null, options)
    }

    private fun fitsWire(bytes: ByteArray): Boolean = (bytes.size.toLong() * 4L + 2L) / 3L <= PicturePlugin.MAX_DATA_CHARS

    const val MAX_URI_BYTES = 16 * 1024 * 1024
}
