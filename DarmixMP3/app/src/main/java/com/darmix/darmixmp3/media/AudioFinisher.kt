package com.darmix.darmixmp3.media

import android.util.Log
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

object AudioFinisher {

    fun finish(input: File, folder: File, tags: AudioTags): File = try {
        convert(input, folder, tags)
    } catch (error: IOException) {
        Log.w("AudioFinisher", "Se usará el extractor del sistema", error)
        val track = TrackExtractor.extract(input, folder)
        if (track.extension == "m4a") convert(track, folder, tags) else track
    }

    private fun convert(input: File, folder: File, tags: AudioTags): File {
        val header = ByteArray(8)
        RandomAccessFile(input, "r").use { it.readFully(header) }
        val webm = header[0] == 0x1A.toByte() && header[1] == 0x45.toByte() &&
            header[2] == 0xDF.toByte() && header[3] == 0xA3.toByte()
        val mp4 = String(header, 4, 4, Charsets.ISO_8859_1) == "ftyp"
        return when {
            webm -> File(folder, "final.ogg").also { OggOpusRemuxer.remux(input, it, tags) }
            mp4 -> File(folder, "final.m4a").also { Mp4Remuxer.remux(input, it, tags) }
            else -> throw MediaFormatException("Contenedor no reconocido")
        }
    }
}
