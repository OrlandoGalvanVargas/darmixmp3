package com.darmix.darmixmp3.data

import androidx.annotation.StringRes
import com.darmix.darmixmp3.R

enum class Quality(
    @StringRes val label: Int,
    @StringRes val hint: Int,
    val selector: String
) {
    ORIGINAL(
        R.string.quality_original,
        R.string.quality_original_hint,
        "bestaudio[acodec=opus][format_id!*=drc]/bestaudio[format_id!*=drc]/bestaudio/best"
    ),
    COMPATIBLE(
        R.string.quality_compatible,
        R.string.quality_compatible_hint,
        "bestaudio[ext=m4a][acodec^=mp4a][format_id!*=drc]/bestaudio[acodec^=mp4a]/bestaudio/best"
    ),
    LIGHT(
        R.string.quality_light,
        R.string.quality_light_hint,
        "bestaudio[acodec=opus][abr<=80][format_id!*=drc]/worstaudio[acodec=opus][abr>=45]/bestaudio[abr<=80]/bestaudio/best"
    );

    companion object {
        fun from(name: String?): Quality = entries.firstOrNull { it.name == name } ?: ORIGINAL
    }
}
