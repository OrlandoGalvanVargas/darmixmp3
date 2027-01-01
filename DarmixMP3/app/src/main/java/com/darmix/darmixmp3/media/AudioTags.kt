package com.darmix.darmixmp3.media

data class AudioTags(
    val title: String,
    val artist: String,
    val album: String? = null,
    val year: String? = null,
    val sourceUrl: String? = null,
    val coverJpeg: ByteArray? = null,
    val coverWidth: Int = 0,
    val coverHeight: Int = 0
)
