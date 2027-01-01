package com.darmix.darmixmp3.engine

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

object Http {

    fun redirectOf(url: String): String {
        val connection = open(url)
        connection.instanceFollowRedirects = false
        try {
            val location = connection.getHeaderField("Location")
            if (connection.responseCode !in 300..399 || location == null) {
                throw IOException("HTTP ${connection.responseCode}")
            }
            return location
        } finally {
            connection.disconnect()
        }
    }

    fun text(url: String): String = String(bytes(url, 1024 * 1024), Charsets.UTF_8)

    fun bytes(url: String, limit: Int): ByteArray {
        val connection = open(url)
        try {
            requireOk(connection)
            val result = java.io.ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    result.write(buffer, 0, read)
                    if (result.size() > limit) throw IOException("Respuesta demasiado grande")
                }
            }
            return result.toByteArray()
        } finally {
            connection.disconnect()
        }
    }

    fun download(url: String, target: File): String {
        val connection = open(url)
        try {
            requireOk(connection)
            val digest = MessageDigest.getInstance("SHA-256")
            connection.inputStream.use { input ->
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        digest.update(buffer, 0, read)
                        output.write(buffer, 0, read)
                    }
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        } finally {
            connection.disconnect()
        }
    }

    private fun requireOk(connection: HttpURLConnection) {
        if (connection.responseCode != HttpURLConnection.HTTP_OK) {
            throw IOException("HTTP ${connection.responseCode}")
        }
    }

    private fun open(url: String): HttpURLConnection {
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 12_000
        connection.readTimeout = 25_000
        connection.setRequestProperty("User-Agent", "DarmixMP3")
        return connection
    }
}
