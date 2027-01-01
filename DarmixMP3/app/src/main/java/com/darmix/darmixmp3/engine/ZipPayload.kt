package com.darmix.darmixmp3.engine

import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipInputStream

object ZipPayload {

    private const val MAX_PREFIX = 4096

    fun extract(archive: File, target: File) {
        val root = target.canonicalPath + File.separator
        var files = 0
        BufferedInputStream(FileInputStream(archive), 128 * 1024).use { stream ->
            skipPrefix(stream)
            val zip = ZipInputStream(stream)
            while (true) {
                val entry = zip.nextEntry ?: break
                val destination = File(target, entry.name)
                if (!destination.canonicalPath.startsWith(root)) throw IOException("Ruta no válida")
                if (entry.isDirectory) {
                    destination.mkdirs()
                } else {
                    destination.parentFile?.mkdirs()
                    destination.outputStream().use { zip.copyTo(it) }
                    files++
                }
            }
        }
        if (files == 0 || !File(target, "__main__.py").isFile) {
            throw IOException("El paquete del motor no es válido")
        }
    }

    private fun skipPrefix(stream: InputStream) {
        val buffer = ByteArray(MAX_PREFIX)
        stream.mark(MAX_PREFIX + 1)
        var length = 0
        while (length < buffer.size) {
            val read = stream.read(buffer, length, buffer.size - length)
            if (read < 0) break
            length += read
        }
        val start = (0..length - 4).firstOrNull {
            buffer[it] == 0x50.toByte() && buffer[it + 1] == 0x4B.toByte() &&
                buffer[it + 2] == 0x03.toByte() && buffer[it + 3] == 0x04.toByte()
        } ?: throw IOException("El paquete del motor no es un zip")
        stream.reset()
        var remaining = start.toLong()
        while (remaining > 0) {
            val skipped = stream.skip(remaining)
            if (skipped <= 0) throw IOException("El paquete del motor está incompleto")
            remaining -= skipped
        }
    }
}
