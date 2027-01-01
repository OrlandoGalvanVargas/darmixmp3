package com.darmix.darmixmp3.data

object YouTubeLinks {

    private val patterns = listOf(
        Regex("""youtu\.be/([A-Za-z0-9_-]{11})(?![A-Za-z0-9_-])""", RegexOption.IGNORE_CASE),
        Regex(
            """youtube(?:-nocookie)?\.com/(?:shorts|embed|live|v|e)/([A-Za-z0-9_-]{11})(?![A-Za-z0-9_-])""",
            RegexOption.IGNORE_CASE
        ),
        Regex(
            """youtube\.com/watch/?\?(?:[^\s#]*&)?v=([A-Za-z0-9_-]{11})(?![A-Za-z0-9_-])""",
            RegexOption.IGNORE_CASE
        )
    )

    fun videoId(text: String?): String? {
        if (text.isNullOrBlank()) return null
        return patterns.firstNotNullOfOrNull { it.find(text)?.groupValues?.get(1) }
    }

    fun watchUrl(videoId: String): String = "https://www.youtube.com/watch?v=$videoId"
}
