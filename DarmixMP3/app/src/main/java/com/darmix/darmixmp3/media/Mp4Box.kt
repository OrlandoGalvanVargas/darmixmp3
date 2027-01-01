package com.darmix.darmixmp3.media

import java.io.IOException
import java.io.RandomAccessFile

class MediaFormatException(message: String) : IOException(message)

data class BoxRef(val type: String, val offset: Long, val headerSize: Int, val size: Long) {
    val payloadOffset: Long get() = offset + headerSize
    val end: Long get() = offset + size
}

fun box(type: String, vararg parts: ByteArray): ByteArray {
    val writer = ByteWriter()
    writer.u32(8 + parts.sumOf { it.size })
    writer.ascii(type)
    parts.forEach { writer.bytes(it) }
    return writer.toByteArray()
}

fun fullBox(type: String, version: Int, flags: Int, payload: ByteArray): ByteArray =
    box(type, ByteWriter().u32((version shl 24) or flags).bytes(payload).toByteArray())

fun readTopLevelBoxes(file: RandomAccessFile): List<BoxRef> {
    val boxes = ArrayList<BoxRef>()
    val length = file.length()
    var position = 0L
    while (position + 8 <= length) {
        file.seek(position)
        var size = file.readInt().toLong() and 0xFFFFFFFFL
        val typeBytes = ByteArray(4)
        file.readFully(typeBytes)
        var header = 8
        if (size == 1L) {
            size = file.readLong()
            header = 16
        } else if (size == 0L) {
            size = length - position
        }
        if (size < header || position + size > length) {
            throw MediaFormatException("Caja MP4 incompleta")
        }
        boxes.add(BoxRef(String(typeBytes, Charsets.ISO_8859_1), position, header, size))
        position += size
    }
    return boxes
}

class ByteView(val data: ByteArray, val start: Int = 0, val end: Int = data.size) {

    fun u8(offset: Int): Int = data[checked(offset, 1)].toInt() and 0xFF

    fun u16(offset: Int): Int = (u8(offset) shl 8) or u8(offset + 1)

    fun i32(offset: Int): Int = (u16(offset) shl 16) or u16(offset + 2)

    fun u32(offset: Int): Long = i32(offset).toLong() and 0xFFFFFFFFL

    fun i64(offset: Int): Long = (u32(offset) shl 32) or u32(offset + 4)

    fun copy(from: Int = 0, to: Int = end - start): ByteArray =
        data.copyOfRange(start + from, start + to)

    fun children(from: Int = 0): List<BoxView> {
        val result = ArrayList<BoxView>()
        var position = start + from
        while (position + 8 <= end) {
            val view = ByteView(data, position, end)
            val size = view.u32(0)
            if (size < 8 || position + size > end) break
            val type = String(data, position + 4, 4, Charsets.ISO_8859_1)
            val boxEnd = position + size.toInt()
            result.add(
                BoxView(
                    type = type,
                    whole = ByteView(data, position, boxEnd),
                    payload = ByteView(data, position + 8, boxEnd)
                )
            )
            position = boxEnd
        }
        return result
    }

    fun child(type: String, from: Int = 0): ByteView? =
        children(from).firstOrNull { it.type == type }?.payload

    fun path(vararg types: String): ByteView? {
        var current: ByteView? = this
        for (type in types) current = current?.child(type)
        return current
    }

    private fun checked(offset: Int, count: Int): Int {
        val position = start + offset
        if (position < start || position + count > end) {
            throw MediaFormatException("Lectura fuera de la caja MP4")
        }
        return position
    }
}

class BoxView(val type: String, val whole: ByteView, val payload: ByteView)
