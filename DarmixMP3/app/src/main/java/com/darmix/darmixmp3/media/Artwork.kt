package com.darmix.darmixmp3.media

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.darmix.darmixmp3.engine.Http
import java.io.ByteArrayOutputStream
import java.io.IOException

class Cover(val jpeg: ByteArray, val size: Int)

object Artwork {

    private const val TARGET = 640
    private val variants = listOf("maxresdefault", "sddefault", "hqdefault")

    fun fetch(videoId: String): Cover? {
        for (variant in variants) {
            try {
                val bytes = Http.bytes("https://i.ytimg.com/vi/$videoId/$variant.jpg", 4 * 1024 * 1024)
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: continue
                return square(bitmap, variant != "maxresdefault")
            } catch (error: IOException) {
                Log.d("Artwork", "Sin portada $variant")
            }
        }
        return null
    }

    private fun square(source: Bitmap, letterboxed: Boolean): Cover {
        val visible = if (letterboxed) source.width * 9 / 16 else source.height
        val side = minOf(source.width, source.height, visible)
        val crop = Bitmap.createBitmap(
            source,
            (source.width - side) / 2,
            (source.height - side) / 2,
            side,
            side
        )
        val size = minOf(TARGET, side)
        val scaled = Bitmap.createScaledBitmap(crop, size, size, true)
        val output = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 88, output)
        return Cover(output.toByteArray(), size)
    }
}
