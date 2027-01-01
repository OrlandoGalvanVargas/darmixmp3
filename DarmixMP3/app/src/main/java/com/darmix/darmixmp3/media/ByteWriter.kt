package com.darmix.darmixmp3.media

import java.io.ByteArrayOutputStream

class ByteWriter {
    private val out = ByteArrayOutputStream()

    val size: Int get() = out.size()

    fun u8(value: Int): ByteWriter {
        out.write(value and 0xFF)
        return this
    }

    fun u16(value: Int): ByteWriter = u8(value shr 8).u8(value)

    fun u32(value: Long): ByteWriter = u16((value shr 16).toInt()).u16(value.toInt())

    fun u32(value: Int): ByteWriter = u32(value.toLong())

    fun u64(value: Long): ByteWriter = u32(value ushr 32).u32(value and 0xFFFFFFFFL)

    fun u32le(value: Int): ByteWriter =
        u8(value).u8(value shr 8).u8(value shr 16).u8(value ushr 24)

    fun u64le(value: Long): ByteWriter =
        u32le(value.toInt()).u32le((value ushr 32).toInt())

    fun ascii(value: String): ByteWriter = bytes(value.toByteArray(Charsets.ISO_8859_1))

    fun bytes(value: ByteArray): ByteWriter {
        out.write(value, 0, value.size)
        return this
    }

    fun zeros(count: Int): ByteWriter = bytes(ByteArray(count))

    fun toByteArray(): ByteArray = out.toByteArray()
}
