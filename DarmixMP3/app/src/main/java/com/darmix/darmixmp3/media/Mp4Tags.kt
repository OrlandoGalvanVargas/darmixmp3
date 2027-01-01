package com.darmix.darmixmp3.media

object Mp4Tags {

    fun userData(tags: AudioTags): ByteArray {
        val items = ArrayList<ByteArray>()
        text(items, "\u00A9nam", tags.title)
        text(items, "\u00A9ART", tags.artist)
        text(items, "aART", tags.artist)
        text(items, "\u00A9alb", tags.album)
        text(items, "\u00A9day", tags.year)
        text(items, "\u00A9cmt", tags.sourceUrl)
        tags.coverJpeg?.let { items.add(box("covr", data(13, it))) }
        val handler = fullBox(
            "hdlr", 0, 0,
            ByteWriter().u32(0).ascii("mdirappl").zeros(9).toByteArray()
        )
        val meta = fullBox("meta", 0, 0, handler + box("ilst", *items.toTypedArray()))
        return box("udta", meta)
    }

    private fun text(items: MutableList<ByteArray>, type: String, value: String?) {
        if (value.isNullOrBlank()) return
        items.add(box(type, data(1, value.toByteArray(Charsets.UTF_8))))
    }

    private fun data(kind: Int, value: ByteArray): ByteArray =
        box("data", ByteWriter().u32(kind).u32(0).bytes(value).toByteArray())
}
