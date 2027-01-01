package com.darmix.darmixmp3.data

data class TrackName(val title: String, val artist: String)

object TrackNaming {

    private val noise = Regex(
        """\s*[(\[\{][^()\[\]\{\}]*\b(?:official|oficial|video\s*oficial|audio|lyrics?|letra|visuali[sz]er|video\s*clip|videoclip|music\s*video|hd|hq|4k|m/?v|remastered\s+video)\b[^()\[\]\{\}]*[)\]\}]""",
        RegexOption.IGNORE_CASE
    )
    private val keep = Regex(
        """\b(?:remix|live|en\s+vivo|ac[uú]stic[oa]?|acoustic|cover|feat|ft|instrumental|karaoke|version|versi[oó]n)\b""",
        RegexOption.IGNORE_CASE
    )
    private val separator = Regex("""\s+[\-–—]\s+""")
    private val vevo = Regex("""VEVO$""", RegexOption.IGNORE_CASE)
    private val topic = Regex("""\s+-\s+(?:Topic|Tema)$""", RegexOption.IGNORE_CASE)
    private val camel = Regex("""(?<=\p{Ll})(?=\p{Lu})""")
    private val spaces = Regex("""\s+""")
    private val forbidden = Regex("""[\\/:*?"<>|\p{Cntrl}]""")

    fun resolve(rawTitle: String, track: String?, artist: String?, channel: String?): TrackName {
        val channelName = cleanChannel(channel)
        if (!track.isNullOrBlank() && !artist.isNullOrBlank()) {
            return TrackName(track.trim(), artist.trim())
        }
        val title = cleanTitle(rawTitle)
        val parts = title.split(separator, limit = 2)
        if (parts.size == 2 && parts.all { it.isNotBlank() }) {
            return TrackName(parts[1].trim(), parts[0].trim())
        }
        return TrackName(title.ifBlank { rawTitle.trim() }, artist?.trim().orEmpty().ifBlank { channelName })
    }

    fun fileName(name: TrackName, fallback: String): String {
        val base = if (name.artist.isBlank()) name.title else "${name.artist} - ${name.title}"
        val clean = base.replace(forbidden, " ").replace(spaces, " ").trim().trimStart('.')
        return truncate(clean, 150).trim().trimEnd('.').ifBlank { fallback }
    }

    private fun cleanTitle(value: String): String =
        value.replace(noise) { if (keep.containsMatchIn(it.value)) it.value else "" }
            .replace(spaces, " ")
            .trim()

    private fun cleanChannel(value: String?): String {
        if (value.isNullOrBlank()) return ""
        val name = value.trim().replace(topic, "")
        if (!vevo.containsMatchIn(name)) return name
        return name.replace(vevo, "").replace(camel, " ").trim()
    }

    private fun truncate(value: String, maxBytes: Int): String {
        var bytes = 0
        var end = 0
        while (end < value.length) {
            val point = value.codePointAt(end)
            val size = when {
                point < 0x80 -> 1
                point < 0x800 -> 2
                point < 0x10000 -> 3
                else -> 4
            }
            if (bytes + size > maxBytes) break
            bytes += size
            end += Character.charCount(point)
        }
        return value.substring(0, end)
    }
}
