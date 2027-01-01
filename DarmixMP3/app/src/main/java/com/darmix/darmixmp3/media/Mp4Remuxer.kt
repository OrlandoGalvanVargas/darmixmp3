package com.darmix.darmixmp3.media

import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.io.RandomAccessFile

object Mp4Remuxer {

    private const val SAMPLES_PER_CHUNK = 43
    private const val MAX_MOOV_BYTES = 64L * 1024 * 1024
    private const val COPY_BUFFER = 256 * 1024

    fun remux(input: File, output: File, tags: AudioTags) {
        RandomAccessFile(input, "r").use { source ->
            val boxes = readTopLevelBoxes(source)
            val moov = boxes.firstOrNull { it.type == "moov" }
                ?: throw MediaFormatException("El archivo no contiene moov")
            val moovView = ByteView(readPayload(source, moov))
            requireAudioOnly(moovView)
            BufferedOutputStream(FileOutputStream(output), COPY_BUFFER).use { sink ->
                if (boxes.any { it.type == "moof" }) {
                    writeFromFragments(source, boxes, moovView, tags, sink)
                } else {
                    writeFromProgressive(source, boxes, moovView, tags, sink)
                }
            }
        }
    }

    private fun requireAudioOnly(moov: ByteView) {
        val tracks = moov.children().filter { it.type == "trak" }
        if (tracks.size != 1) throw MediaFormatException("Se esperaba una sola pista")
        val handler = tracks.first().payload.path("mdia", "hdlr")
            ?: throw MediaFormatException("Pista sin hdlr")
        if (String(handler.copy(8, 12), Charsets.ISO_8859_1) != "soun") {
            throw MediaFormatException("La pista no es de audio")
        }
    }

    private class Samples {
        var sizes = IntArray(8192)
        var durations = IntArray(8192)
        var count = 0
        val ranges = ArrayList<LongArray>()
        var bytes = 0L
        var duration = 0L

        fun add(size: Int, length: Int) {
            if (count == sizes.size) {
                sizes = sizes.copyOf(count * 2)
                durations = durations.copyOf(count * 2)
            }
            sizes[count] = size
            durations[count] = length
            count++
            bytes += size
            duration += length
        }

        fun addRange(offset: Long, length: Long) {
            val last = ranges.lastOrNull()
            if (last != null && last[0] + last[1] == offset) {
                last[1] += length
            } else {
                ranges.add(longArrayOf(offset, length))
            }
        }
    }

    private fun writeFromFragments(
        source: RandomAccessFile,
        boxes: List<BoxRef>,
        moov: ByteView,
        tags: AudioTags,
        sink: OutputStream
    ) {
        val trex = moov.path("mvex", "trex")
        val defaultDuration = trex?.i32(12) ?: 0
        val defaultSize = trex?.i32(16) ?: 0
        val samples = Samples()
        for (moof in boxes) {
            if (moof.type != "moof") continue
            val view = ByteView(readPayload(source, moof))
            for (traf in view.children()) {
                if (traf.type == "traf") {
                    readTraf(traf.payload, moof.offset, defaultDuration, defaultSize, samples)
                }
            }
        }
        if (samples.count == 0) throw MediaFormatException("El archivo no contiene audio")
        for (range in samples.ranges) {
            if (range[0] < 0 || range[0] + range[1] > source.length()) {
                throw MediaFormatException("Descarga incompleta")
            }
        }
        if (samples.bytes > 0xF0000000L) throw MediaFormatException("Archivo demasiado grande")

        val fileType = fileTypeBox()
        val draft = buildMoov(moov, samples, 0L, tags)
        val dataStart = fileType.size + draft.size + 8L
        sink.write(fileType)
        sink.write(buildMoov(moov, samples, dataStart, tags))
        sink.write(ByteWriter().u32(samples.bytes + 8).ascii("mdat").toByteArray())
        for (range in samples.ranges) copyRange(source, range[0], range[1], sink)
    }

    private fun readTraf(
        traf: ByteView,
        moofOffset: Long,
        trexDuration: Int,
        trexSize: Int,
        samples: Samples
    ) {
        val tfhd = traf.child("tfhd") ?: throw MediaFormatException("Fragmento sin tfhd")
        val flags = tfhd.i32(0) and 0xFFFFFF
        var cursor = 8
        var base = moofOffset
        if (flags and 0x1 != 0) {
            base = tfhd.i64(cursor)
            cursor += 8
        }
        if (flags and 0x2 != 0) cursor += 4
        var duration = trexDuration
        if (flags and 0x8 != 0) {
            duration = tfhd.i32(cursor)
            cursor += 4
        }
        var size = trexSize
        if (flags and 0x10 != 0) size = tfhd.i32(cursor)

        var next = base
        for (child in traf.children()) {
            if (child.type != "trun") continue
            val trun = child.payload
            val runFlags = trun.i32(0) and 0xFFFFFF
            val count = trun.i32(4)
            var position = 8
            var start = next
            if (runFlags and 0x1 != 0) {
                start = base + trun.i32(position)
                position += 4
            }
            if (runFlags and 0x4 != 0) position += 4
            var total = 0L
            for (index in 0 until count) {
                var sampleDuration = duration
                var sampleSize = size
                if (runFlags and 0x100 != 0) {
                    sampleDuration = trun.i32(position)
                    position += 4
                }
                if (runFlags and 0x200 != 0) {
                    sampleSize = trun.i32(position)
                    position += 4
                }
                if (runFlags and 0x400 != 0) position += 4
                if (runFlags and 0x800 != 0) position += 4
                if (sampleSize < 0) throw MediaFormatException("Muestra no válida")
                samples.add(sampleSize, sampleDuration)
                total += sampleSize
            }
            if (total > 0) samples.addRange(start, total)
            next = start + total
        }
    }

    private fun buildMoov(
        moov: ByteView,
        samples: Samples,
        dataStart: Long,
        tags: AudioTags
    ): ByteArray {
        val mvhd = moov.child("mvhd") ?: throw MediaFormatException("moov sin mvhd")
        val movieScale = timescaleOf(mvhd)
        val trak = moov.child("trak") ?: throw MediaFormatException("moov sin trak")
        val tkhd = trak.child("tkhd") ?: throw MediaFormatException("trak sin tkhd")
        val mdia = trak.child("mdia") ?: throw MediaFormatException("trak sin mdia")
        val mdhd = mdia.child("mdhd") ?: throw MediaFormatException("mdia sin mdhd")
        val mediaScale = timescaleOf(mdhd)
        val minf = mdia.child("minf") ?: throw MediaFormatException("mdia sin minf")
        val stsd = minf.child("stbl")?.children()?.firstOrNull { it.type == "stsd" }
            ?: throw MediaFormatException("stbl sin stsd")
        if (movieScale <= 0 || mediaScale <= 0) throw MediaFormatException("Escala no válida")

        val mediaTime = readMediaTime(trak)
        val playable = (samples.duration - mediaTime).coerceAtLeast(0)
        val movieDuration = playable * movieScale / mediaScale

        val table = box(
            "stbl",
            stsd.whole.copy(),
            buildStts(samples),
            buildStsc(samples),
            buildStsz(samples),
            buildChunkOffsets(samples, dataStart)
        )
        val mediaInfo = ArrayList<ByteArray>()
        minf.children().filter { it.type != "stbl" }.forEach { mediaInfo.add(it.whole.copy()) }
        mediaInfo.add(table)

        val media = ArrayList<ByteArray>()
        media.add(box("mdhd", withDuration(mdhd, samples.duration, 12, 20)))
        mdia.children().filter { it.type != "mdhd" && it.type != "minf" }
            .forEach { media.add(it.whole.copy()) }
        media.add(box("minf", *mediaInfo.toTypedArray()))

        val track = ArrayList<ByteArray>()
        track.add(box("tkhd", withDuration(tkhd, movieDuration, 16, 24)))
        if (mediaTime > 0) {
            val entry = ByteWriter().u32(1).u32(movieDuration).u32(mediaTime).u32(0x00010000)
            track.add(box("edts", fullBox("elst", 0, 0, entry.toByteArray())))
        }
        track.add(box("mdia", *media.toTypedArray()))

        return box(
            "moov",
            box("mvhd", withDuration(mvhd, movieDuration, 12, 20)),
            box("trak", *track.toTypedArray()),
            Mp4Tags.userData(tags)
        )
    }

    private fun readMediaTime(trak: ByteView): Long {
        val elst = trak.path("edts", "elst") ?: return 0
        if (elst.i32(4) != 1) return 0
        val time = if (elst.u8(0) == 1) elst.i64(16) else elst.i32(12).toLong()
        return time.coerceAtLeast(0)
    }

    private fun timescaleOf(header: ByteView): Long =
        header.u32(if (header.u8(0) == 1) 20 else 12)

    private fun withDuration(
        header: ByteView,
        duration: Long,
        timescaleOffset: Int,
        longOffset: Int
    ): ByteArray {
        val bytes = header.copy()
        if (header.u8(0) == 1) {
            val value = ByteWriter().u64(duration).toByteArray()
            value.copyInto(bytes, longOffset + 4)
        } else {
            val value = ByteWriter().u32(duration.coerceAtMost(0xFFFFFFFEL)).toByteArray()
            value.copyInto(bytes, timescaleOffset + 4)
        }
        return bytes
    }

    private fun buildStts(samples: Samples): ByteArray {
        val entries = ByteWriter()
        var groups = 0
        var index = 0
        while (index < samples.count) {
            val value = samples.durations[index]
            var end = index + 1
            while (end < samples.count && samples.durations[end] == value) end++
            entries.u32(end - index).u32(value)
            groups++
            index = end
        }
        return fullBox("stts", 0, 0, ByteWriter().u32(groups).bytes(entries.toByteArray()).toByteArray())
    }

    private fun buildStsc(samples: Samples): ByteArray {
        val fullChunks = samples.count / SAMPLES_PER_CHUNK
        val rest = samples.count % SAMPLES_PER_CHUNK
        val entries = ByteWriter()
        var groups = 0
        if (fullChunks > 0) {
            entries.u32(1).u32(SAMPLES_PER_CHUNK).u32(1)
            groups++
        }
        if (rest > 0) {
            entries.u32(fullChunks + 1).u32(rest).u32(1)
            groups++
        }
        return fullBox("stsc", 0, 0, ByteWriter().u32(groups).bytes(entries.toByteArray()).toByteArray())
    }

    private fun buildStsz(samples: Samples): ByteArray {
        val writer = ByteWriter().u32(0).u32(samples.count)
        for (index in 0 until samples.count) writer.u32(samples.sizes[index])
        return fullBox("stsz", 0, 0, writer.toByteArray())
    }

    private fun buildChunkOffsets(samples: Samples, dataStart: Long): ByteArray {
        val chunks = (samples.count + SAMPLES_PER_CHUNK - 1) / SAMPLES_PER_CHUNK
        val writer = ByteWriter().u32(chunks)
        var offset = dataStart
        for (index in 0 until samples.count) {
            if (index % SAMPLES_PER_CHUNK == 0) writer.u32(offset)
            offset += samples.sizes[index]
        }
        return fullBox("stco", 0, 0, writer.toByteArray())
    }

    private fun writeFromProgressive(
        source: RandomAccessFile,
        boxes: List<BoxRef>,
        moov: ByteView,
        tags: AudioTags,
        sink: OutputStream
    ) {
        val kept = moov.children().filter { it.type != "udta" }.map { it.whole.copy() }
        val rebuilt = box("moov", *kept.toTypedArray(), Mp4Tags.userData(tags))
        val fileType = fileTypeBox()
        val media = boxes.filter { it.type == "mdat" }
        if (media.isEmpty()) throw MediaFormatException("El archivo no contiene audio")

        val moves = ArrayList<LongArray>()
        var position = (fileType.size + rebuilt.size).toLong()
        for (chunk in media) {
            moves.add(longArrayOf(chunk.offset, chunk.end, position - chunk.offset))
            position += chunk.size
        }
        if (position > 0xFFFFFFFFL) throw MediaFormatException("Archivo demasiado grande")
        shiftOffsets(ByteView(rebuilt, 8), moves)
        sink.write(fileType)
        sink.write(rebuilt)
        for (chunk in media) copyRange(source, chunk.offset, chunk.size, sink)
    }

    private fun shiftOffsets(moov: ByteView, moves: List<LongArray>) {
        for (trak in moov.children()) {
            if (trak.type != "trak") continue
            val table = trak.payload.path("mdia", "minf", "stbl") ?: continue
            for (entry in table.children()) {
                val wide = entry.type == "co64"
                if (!wide && entry.type != "stco") continue
                val view = entry.payload
                val step = if (wide) 8 else 4
                for (index in 0 until view.i32(4)) {
                    val at = 8 + index * step
                    val old = if (wide) view.i64(at) else view.u32(at)
                    val move = moves.firstOrNull { old >= it[0] && old < it[1] }
                        ?: throw MediaFormatException("Desplazamiento no válido")
                    val moved = old + move[2]
                    val bytes = if (wide) {
                        ByteWriter().u64(moved).toByteArray()
                    } else {
                        ByteWriter().u32(moved).toByteArray()
                    }
                    bytes.copyInto(view.data, view.start + at)
                }
            }
        }
    }

    private fun fileTypeBox(): ByteArray =
        box("ftyp", ByteWriter().ascii("M4A ").u32(512).ascii("M4A isommp42").toByteArray())

    private fun readPayload(source: RandomAccessFile, ref: BoxRef): ByteArray {
        val length = ref.size - ref.headerSize
        if (length > MAX_MOOV_BYTES) throw MediaFormatException("Índice demasiado grande")
        val bytes = ByteArray(length.toInt())
        source.seek(ref.payloadOffset)
        source.readFully(bytes)
        return bytes
    }

    private fun copyRange(source: RandomAccessFile, offset: Long, length: Long, sink: OutputStream) {
        val buffer = ByteArray(COPY_BUFFER)
        source.seek(offset)
        var remaining = length
        while (remaining > 0) {
            val read = source.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
            if (read < 0) throw MediaFormatException("Descarga incompleta")
            sink.write(buffer, 0, read)
            remaining -= read
        }
    }
}
