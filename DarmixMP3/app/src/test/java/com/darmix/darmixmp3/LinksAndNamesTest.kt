package com.darmix.darmixmp3

import com.darmix.darmixmp3.data.TrackName
import com.darmix.darmixmp3.data.TrackNaming
import com.darmix.darmixmp3.data.YouTubeLinks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LinksAndNamesTest {

    @Test
    fun recognizesEveryLinkFormat() {
        listOf(
            "https://youtu.be/dQw4w9WgXcQ?si=abc123",
            "Mira esto https://www.youtube.com/watch?v=dQw4w9WgXcQ&list=RD1&index=2",
            "https://m.youtube.com/watch?app=desktop&v=dQw4w9WgXcQ",
            "https://music.youtube.com/watch?v=dQw4w9WgXcQ&si=x",
            "https://youtube.com/shorts/dQw4w9WgXcQ?feature=share",
            "https://www.youtube.com/live/dQw4w9WgXcQ",
            "https://www.youtube.com/embed/dQw4w9WgXcQ"
        ).forEach { assertEquals(it, "dQw4w9WgXcQ", YouTubeLinks.videoId(it)) }
    }

    @Test
    fun rejectsOtherText() {
        listOf(null, "", "hola", "https://www.youtube.com/playlist?list=PL123", "https://youtu.be/corto")
            .forEach { assertNull(YouTubeLinks.videoId(it)) }
    }

    @Test
    fun cleansTitles() {
        assertEquals(
            TrackName("Eres", "Café Tacvba"),
            TrackNaming.resolve("Café Tacvba - Eres (Video Oficial)", null, null, "CafeTacvbaVEVO")
        )
        assertEquals(
            TrackName("Song (Live at Wembley) [Official Remix]", "Artist"),
            TrackNaming.resolve("Artist - Song (Live at Wembley) [Official Remix] (Lyrics)", null, null, "x")
        )
        assertEquals(
            TrackName("Tema", "Banda Grande"),
            TrackNaming.resolve("Tema [Official Audio]", null, null, "BandaGrandeVEVO")
        )
        assertEquals(TrackName("A", "B"), TrackNaming.resolve("lo que sea", "A", "B", "C"))
        assertEquals(TrackName("Tema", "Grupo"), TrackNaming.resolve("Tema", null, null, "Grupo - Topic"))
    }

    @Test
    fun buildsSafeFileNames() {
        assertEquals("AC DC - ¿Qué", TrackNaming.fileName(TrackName("¿Qué?", "AC/DC"), "id"))
        assertEquals("id", TrackNaming.fileName(TrackName("???", ""), "id"))
        val long = TrackNaming.fileName(TrackName("日".repeat(200), "x"), "id")
        assertTrue(long.toByteArray().size <= 150)
    }
}
