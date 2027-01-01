package com.darmix.darmixmp3.media

import java.io.BufferedInputStream
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.InputStream

class WebmOpusReader(file: File) : AutoCloseable {

    interface Sink {
        fun onHeader(opusHead: ByteArray)
        fun onPacket(packet: ByteArray, discardNanos: Long)
    }

    private val length = file.length()
    private val input: InputStream = BufferedInputStream(FileInputStream(file), 256 * 1024)
    private var position = 0L
    private var opusTrack = -1L
    private var headerSent = false

    fun read(sink: Sink) {
        parse(length, sink)
        if (!headerSent) throw MediaFormatException("El archivo no contiene audio Opus")
    }

    private fun parse(end: Long, sink: Sink) {
        while (position < end) {
            val id = readId()
            val size = readSize()
            when (id) {
                ID_SEGMENT, ID_CLUSTER, ID_TRACKS -> Unit
                ID_TRACK_ENTRY -> readTrack(bounded(size), sink)
                ID_SIMPLE_BLOCK -> readBlock(readBytes(bounded(size)), 0, sink)
                ID_BLOCK_GROUP -> readGroup(bounded(size), sink)
                else -> skip(bounded(size))
            }
        }
    }

    private fun readTrack(size: Long, sink: Sink) {
        val end = position + size
        var number = 0L
        var codec = ""
        var head: ByteArray? = null
        while (position < end) {
            val id = readId()
            val length = bounded(readSize())
            when (id) {
                ID_TRACK_NUMBER -> number = unsigned(readBytes(length))
                ID_CODEC_ID -> codec = String(readBytes(length), Charsets.US_ASCII).trimEnd('\u0000')
                ID_CODEC_PRIVATE -> head = readBytes(length)
                else -> skip(length)
            }
        }
        if (codec == "A_OPUS" && opusTrack < 0) {
            val header = head ?: throw MediaFormatException("Pista Opus sin cabecera")
            opusTrack = number
            headerSent = true
            sink.onHeader(header)
        }
    }

    private fun readGroup(size: Long, sink: Sink) {
        val end = position + size
        var block: ByteArray? = null
        var discard = 0L
        while (position < end) {
            val id = readId()
            val length = bounded(readSize())
            when (id) {
                ID_BLOCK -> block = readBytes(length)
                ID_DISCARD_PADDING -> discard = signed(readBytes(length))
                else -> skip(length)
            }
        }
        block?.let { readBlock(it, discard, sink) }
    }

    private fun readBlock(block: ByteArray, discard: Long, sink: Sink) {
        if (block.isEmpty()) throw MediaFormatException("Bloque vacío")
        val width = Integer.numberOfLeadingZeros(block[0].toInt() and 0xFF) - 23
        if (width > 8 || block.size < width + 3) throw MediaFormatException("Bloque no válido")
        var track = (block[0].toInt() and (0xFF shr width)).toLong()
        for (index in 1 until width) track = (track shl 8) or (block[index].toLong() and 0xFF)
        if (track != opusTrack) return
        val flags = block[width + 2].toInt() and 0xFF
        if (flags and 0x06 != 0) throw MediaFormatException("Bloque con lacing")
        sink.onPacket(block.copyOfRange(width + 3, block.size), discard)
    }

    private fun readByte(): Int {
        val value = input.read()
        if (value < 0) throw EOFException("Descarga incompleta")
        position++
        return value
    }

    private fun readId(): Long {
        val first = readByte()
        val width = Integer.numberOfLeadingZeros(first) - 23
        if (width > 4) throw MediaFormatException("Identificador EBML no válido")
        var value = first.toLong()
        repeat(width - 1) { value = (value shl 8) or readByte().toLong() }
        return value
    }

    private fun readSize(): Long {
        val first = readByte()
        val width = Integer.numberOfLeadingZeros(first) - 23
        if (width > 8) throw MediaFormatException("Tamaño EBML no válido")
        val mask = 0xFF shr width
        var value = (first and mask).toLong()
        var unknown = value == mask.toLong()
        repeat(width - 1) {
            val next = readByte()
            if (next != 0xFF) unknown = false
            value = (value shl 8) or next.toLong()
        }
        return if (unknown) -1 else value
    }

    private fun bounded(size: Long): Long {
        if (size < 0) throw MediaFormatException("Elemento sin tamaño")
        if (position + size > length) throw EOFException("Descarga incompleta")
        return size
    }

    private fun readBytes(size: Long): ByteArray {
        if (size > MAX_ELEMENT) throw MediaFormatException("Elemento demasiado grande")
        val bytes = ByteArray(size.toInt())
        var offset = 0
        while (offset < bytes.size) {
            val read = input.read(bytes, offset, bytes.size - offset)
            if (read < 0) throw EOFException("Descarga incompleta")
            offset += read
        }
        position += size
        return bytes
    }

    private fun skip(size: Long) {
        var remaining = size
        while (remaining > 0) {
            val skipped = input.skip(remaining)
            if (skipped > 0) {
                remaining -= skipped
            } else {
                if (input.read() < 0) throw EOFException("Descarga incompleta")
                remaining--
            }
        }
        position += size
    }

    private fun unsigned(bytes: ByteArray): Long =
        bytes.fold(0L) { value, byte -> (value shl 8) or (byte.toLong() and 0xFF) }

    private fun signed(bytes: ByteArray): Long {
        if (bytes.isEmpty()) return 0
        return bytes.drop(1).fold(bytes[0].toLong()) { value, byte ->
            (value shl 8) or (byte.toLong() and 0xFF)
        }
    }

    override fun close() = input.close()

    private companion object {
        const val ID_SEGMENT = 0x18538067L
        const val ID_CLUSTER = 0x1F43B675L
        const val ID_TRACKS = 0x1654AE6BL
        const val ID_TRACK_ENTRY = 0xAEL
        const val ID_TRACK_NUMBER = 0xD7L
        const val ID_CODEC_ID = 0x86L
        const val ID_CODEC_PRIVATE = 0x63A2L
        const val ID_SIMPLE_BLOCK = 0xA3L
        const val ID_BLOCK_GROUP = 0xA0L
        const val ID_BLOCK = 0xA1L
        const val ID_DISCARD_PADDING = 0x75A2L
        const val MAX_ELEMENT = 16L * 1024 * 1024
    }
}
