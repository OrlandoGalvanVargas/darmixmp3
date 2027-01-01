package com.darmix.darmixmp3.media

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import java.io.File
import java.nio.ByteBuffer

object TrackExtractor {

    fun extract(input: File, folder: File): File {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(input.absolutePath)
            val track = (0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")
            } ?: throw MediaFormatException("El archivo no contiene audio")
            val format = extractor.getTrackFormat(track)
            extractor.selectTrack(track)
            val opus = format.getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_AUDIO_OPUS
            if (opus && Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                throw MediaFormatException("Formato no compatible con esta versión de Android")
            }
            val output = File(folder, if (opus) "track.ogg" else "track.m4a")
            val container = if (opus) {
                MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG
            } else {
                MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
            }
            copy(extractor, format, output, container)
            return output
        } finally {
            extractor.release()
        }
    }

    private fun copy(extractor: MediaExtractor, format: MediaFormat, output: File, container: Int) {
        val declared = if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
            format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE)
        } else {
            0
        }
        val buffer = ByteBuffer.allocate(maxOf(declared, 512 * 1024))
        val muxer = MediaMuxer(output.absolutePath, container)
        try {
            val target = muxer.addTrack(format)
            muxer.start()
            val sample = MediaCodec.BufferInfo()
            while (true) {
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) break
                sample.set(0, size, extractor.sampleTime, MediaCodec.BUFFER_FLAG_KEY_FRAME)
                muxer.writeSampleData(target, buffer, sample)
                extractor.advance()
            }
            muxer.stop()
        } finally {
            muxer.release()
        }
    }
}
