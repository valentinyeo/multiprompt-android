package dev.multiprompt.companion.reader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import com.caverock.androidsvg.SVG
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class RepoFaviconCache(private val dir: File) {

    fun file(hash: String): File? =
        if (!isHash(hash)) null
        else File(dir, "repo-$hash.png").takeIf { it.isFile && it.length() > 0 }

    fun path(hash: String): String? = file(hash)?.absolutePath

    fun store(hash: String, ext: String?, bytes: ByteArray): String? {
        val normalized = ext?.lowercase()?.trim() ?: return null
        if (!verify(hash, normalized, bytes)) return null
        path(hash)?.let { return it }
        val bitmap = render(normalized, bytes) ?: return null
        if (!dir.isDirectory && !dir.mkdirs()) return null
        val target = File(dir, "repo-$hash.png")
        val partial = File(dir, "repo-$hash.png.part")
        val written = runCatching {
            FileOutputStream(partial).use { out -> bitmap.compress(Bitmap.CompressFormat.PNG, 100, out) }
        }.getOrDefault(false)
        if (!written) {
            partial.delete()
            return null
        }
        if (!partial.renameTo(target)) {
            target.delete()
            if (!partial.renameTo(target)) {
                partial.delete()
                return null
            }
        }
        return target.takeIf { it.isFile && it.length() > 0 }?.absolutePath
    }

    private fun render(ext: String, bytes: ByteArray): Bitmap? = when (ext) {
        "svg" -> renderSvg(bytes)
        "png" -> square(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
        "ico" -> icoPngFrame(bytes)?.let { frame -> square(BitmapFactory.decodeByteArray(frame, 0, frame.size)) }
            ?: square(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
        else -> null
    }

    private fun renderSvg(bytes: ByteArray): Bitmap? = runCatching {
        val svg = SVG.getFromInputStream(ByteArrayInputStream(bytes))
        if (svg.documentWidth <= 0f || svg.documentHeight <= 0f) {
            svg.setDocumentWidth(SIZE.toFloat())
            svg.setDocumentHeight(SIZE.toFloat())
        }
        val scale = min(SIZE / svg.documentWidth, SIZE / svg.documentHeight)
        val width = svg.documentWidth * scale
        val height = svg.documentHeight * scale
        val bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.translate((SIZE - width) / 2f, (SIZE - height) / 2f)
        canvas.scale(scale, scale)
        svg.renderToCanvas(canvas)
        bitmap
    }.getOrNull()

    private fun square(source: Bitmap?): Bitmap? {
        if (source == null || source.width <= 0 || source.height <= 0) return null
        val out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val scale = min(SIZE.toFloat() / source.width, SIZE.toFloat() / source.height)
        val width = (source.width * scale).roundToInt().coerceAtLeast(1)
        val height = (source.height * scale).roundToInt().coerceAtLeast(1)
        val left = (SIZE - width) / 2
        val top = (SIZE - height) / 2
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        Canvas(out).drawBitmap(source, null, Rect(left, top, left + width, top + height), paint)
        if (source !== out) source.recycle()
        return out
    }

    companion object {
        const val SIZE = 128
        const val MAX_BYTES = 65_536
        private val HASH = Regex("[0-9a-f]{64}")
        private val EXTENSIONS = setOf("svg", "png", "ico")
        private val PNG_SIGNATURE = byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)
        private val dayTileMemo = ConcurrentHashMap<String, Boolean>()

        fun isHash(value: String): Boolean = HASH.matches(value)

        fun isSupportedExtension(value: String): Boolean = value in EXTENSIONS

        fun sha256(bytes: ByteArray): String =
            MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

        fun verify(hash: String, ext: String, bytes: ByteArray): Boolean {
            if (!isHash(hash) || !isSupportedExtension(ext)) return false
            if (bytes.isEmpty() || bytes.size > MAX_BYTES) return false
            return MessageDigest.isEqual(sha256(bytes).toByteArray(Charsets.US_ASCII), hash.toByteArray(Charsets.US_ASCII))
        }

        fun icoPngFrame(bytes: ByteArray): ByteArray? = icoFrames(bytes).firstOrNull { frame ->
            frame.size > PNG_SIGNATURE.size && frame.copyOfRange(0, PNG_SIGNATURE.size).contentEquals(PNG_SIGNATURE)
        }

        fun icoFrames(bytes: ByteArray): List<ByteArray> {
            if (bytes.size < 6) return emptyList()
            if (le16(bytes, 0) != 0 || le16(bytes, 2) != 1) return emptyList()
            val count = le16(bytes, 4)
            if (count <= 0 || 6 + count * 16 > bytes.size) return emptyList()
            val frames = ArrayList<ByteArray>(count)
            for (index in 0 until count) {
                val entry = 6 + index * 16
                val size = le32(bytes, entry + 8)
                val offset = le32(bytes, entry + 12)
                if (size <= 0 || offset < 0 || offset > bytes.size || offset + size > bytes.size) continue
                frames += bytes.copyOfRange(offset, offset + size)
            }
            return frames.sortedByDescending { it.size }
        }

        fun needsDayTile(path: String): Boolean = dayTileMemo.getOrPut(path) {
            runCatching { dayTileNeeded(BitmapFactory.decodeFile(path)) }.getOrDefault(false)
        }

        fun dayTileNeeded(bitmap: Bitmap?): Boolean {
            if (bitmap == null || bitmap.width <= 0 || bitmap.height <= 0) return false
            val stepX = max(1, bitmap.width / 32)
            val stepY = max(1, bitmap.height / 32)
            var total = 0
            var opaque = 0
            var light = 0
            var y = 0
            while (y < bitmap.height) {
                var x = 0
                while (x < bitmap.width) {
                    val pixel = bitmap.getPixel(x, y)
                    total++
                    if (Color.alpha(pixel) >= 32) {
                        opaque++
                        val red = Color.red(pixel)
                        val green = Color.green(pixel)
                        val blue = Color.blue(pixel)
                        val bright = max(red, max(green, blue))
                        val dim = min(red, min(green, blue))
                        if (bright >= 200 && bright - dim <= 48) light++
                    }
                    x += stepX
                }
                y += stepY
            }
            if (total == 0 || opaque == 0) return false
            val transparency = 1f - opaque.toFloat() / total
            return transparency >= 0.15f && light.toFloat() / opaque >= 0.8f
        }

        private fun le16(bytes: ByteArray, offset: Int): Int =
            (bytes[offset].toInt() and 0xff) or ((bytes[offset + 1].toInt() and 0xff) shl 8)

        private fun le32(bytes: ByteArray, offset: Int): Int =
            (bytes[offset].toInt() and 0xff) or ((bytes[offset + 1].toInt() and 0xff) shl 8) or
                ((bytes[offset + 2].toInt() and 0xff) shl 16) or ((bytes[offset + 3].toInt() and 0xff) shl 24)
    }
}
