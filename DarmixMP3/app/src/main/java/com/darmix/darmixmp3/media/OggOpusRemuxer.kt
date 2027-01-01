package com.darmix.darmixmp3.media

import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.Base64

object OggOpusRemuxer {

    fun remux(input: File, output: File, tags: AudioTags) {
        BufferedOutputStream(FileOutputStream(output), 256 * 1024).use { sink ->
            val writer = OggWriter(sink, input.name.hashCode() xor input.length().toInt())
            var pending: ByteArray? = null
            var pendingGranule = 0L
            var granule = 0L
            var preSkip = 0
            WebmOpusReader(input).use { reader ->
                reader.read(object : WebmOpusReader.Sink {
                    override fun onHeader(opusHead: ByteArray) {
                        if (opusHead.size < 19 || String(opusHead, 0, 8, Charsets.US_ASCII) != "OpusHead") {
                            throw MediaFormatException("Cabecera Opus no válida")
                        }
                        preSkip = (opusHead[10].toInt() and 0xFF) or ((opusHead[11].toInt() and 0xFF) shl 8)
                        writer.packet(opusHead, 0)
                        writer.flush(false)
                        writer.packet(comments(tags), 0)
                        writer.flush(false)
                    }

                    override fun onPacket(packet: ByteArray, discardNanos: Long) {
                        if (packet.isEmpty()) return
                        pending?.let { writer.packet(it, pendingGranule) }
                        granule += samplesIn(packet)
                        val discard = (discardNanos * 48 / 1_000_000).coerceAtLeast(0)
                        pending = packet
                        pendingGranule = (granule - discard).coerceAtLeast(preSkip.toLong())
                    }
                })
            }
            val last = pending ?: throw MediaFormatException("El archivo no contiene audio")
            writer.packet(last, pendingGranule)
            writer.flush(true)
        }
    }

    private fun samplesIn(packet: ByteArray): Int {
        val toc = packet[0].toInt() and 0xFF
        val config = toc shr 3
        val frame = when {
            config < 12 -> intArrayOf(480, 960, 1920, 2880)[config and 3]
            config < 16 -> intArrayOf(480, 960)[config and 1]
            else -> intArrayOf(120, 240, 480, 960)[config and 3]
        }
        val frames = when (toc and 3) {
            0 -> 1
            1, 2 -> 2
            else -> if (packet.size > 1) packet[1].toInt() and 0x3F else 0
        }
        return frame * frames
    }

    private fun comments(tags: AudioTags): ByteArray {
        val entries = ArrayList<String>()
        fun put(key: String, value: String?) {
            if (!value.isNullOrBlank()) entries.add("$key=$value")
        }
        put("TITLE", tags.title)
        put("ARTIST", tags.artist)
        put("ALBUMARTIST", tags.artist)
        put("ALBUM", tags.album)
        put("DATE", tags.year)
        put("COMMENT", tags.sourceUrl)
        tags.coverJpeg?.let { put("METADATA_BLOCK_PICTURE", picture(it, tags)) }

        val vendor = "DarmixMP3".toByteArray(Charsets.UTF_8)
        val writer = ByteWriter().ascii("OpusTags").u32le(vendor.size).bytes(vendor).u32le(entries.size)
        for (entry in entries) {
            val bytes = entry.toByteArray(Charsets.UTF_8)
            writer.u32le(bytes.size).bytes(bytes)
        }
        return writer.toByteArray()
    }

    private fun picture(jpeg: ByteArray, tags: AudioTags): String {
        val mime = "image/jpeg"
        val block = ByteWriter()
            .u32(3)
            .u32(mime.length).ascii(mime)
            .u32(0)
            .u32(tags.coverWidth)
            .u32(tags.coverHeight)
            .u32(24)
            .u32(0)
            .u32(jpeg.size).bytes(jpeg)
        return Base64.getEncoder().encodeToString(block.toByteArray())
    }
}

private class OggWriter(private val sink: OutputStream, private val serial: Int) {

    private val body = ByteArrayOutputStream()
    private val lacing = ByteArray(255)
    private var segments = 0
    private var pageGranule = -1L
    private var sequence = 0
    private var continued = false

    fun packet(data: ByteArray, granule: Long) {
        val needed = data.size / 255 + 1
        if (segments > 0 && (segments + needed > 255 || body.size() + data.size > TARGET_PAGE)) {
            flush(false)
        }
        var offset = 0
        while (true) {
            val size = minOf(255, data.size - offset)
            lacing[segments++] = size.toByte()
            body.write(data, offset, size)
            offset += size
            if (size < 255) {
                pageGranule = granule
                if (segments == 255) flush(false)
                return
            }
            if (segments == 255) {
                flush(false)
                continued = true
            }
        }
    }

    fun flush(last: Boolean) {
        if (segments == 0) return
        var flags = 0
        if (continued) flags = flags or 1
        if (sequence == 0) flags = flags or 2
        if (last) flags = flags or 4
        val page = ByteWriter()
            .ascii("OggS")
            .u8(0)
            .u8(flags)
            .u64le(pageGranule)
            .u32le(serial)
            .u32le(sequence++)
            .u32le(0)
            .u8(segments)
            .bytes(lacing.copyOf(segments))
            .bytes(body.toByteArray())
            .toByteArray()
        val crc = checksum(page)
        for (index in 0 until 4) page[22 + index] = (crc ushr (8 * index)).toByte()
        sink.write(page)
        body.reset()
        segments = 0
        pageGranule = -1
        continued = false
    }

    private fun checksum(data: ByteArray): Int {
        var crc = 0
        for (byte in data) crc = (crc shl 8) xor TABLE[((crc ushr 24) xor byte.toInt()) and 0xFF]
        return crc
    }

    private companion object {
        const val TARGET_PAGE = 16 * 1024
        val TABLE = IntArray(256) { index ->
            var value = index shl 24
            repeat(8) { value = if (value < 0) (value shl 1) xor 0x04C11DB7 else value shl 1 }
            value
        }
    }
}
