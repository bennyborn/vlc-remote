package de.bennyborn.vlcremote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EpisodesTest {

    private val folder = listOf(
        "Episode 1.mkv", "Episode 10.mkv", "Episode 2.mkv", "Episode 2.en.srt", "cover.jpg", "Episode 9.mp4",
    )

    @Test
    fun `natural sort order`() {
        val sorted = listOf("Episode 10.mkv", "Episode 2.mkv", "episode 1.mkv", "Episode 02b.mkv").sortedWith(NaturalOrder)
        assertEquals(listOf("episode 1.mkv", "Episode 2.mkv", "Episode 02b.mkv", "Episode 10.mkv"), sorted)
    }

    @Test
    fun `season and episode in scene format`() {
        val sorted = listOf("Show.S02E01.mkv", "Show.S01E10.mkv", "Show.S01E02.mkv").sortedWith(NaturalOrder)
        assertEquals(listOf("Show.S01E02.mkv", "Show.S01E10.mkv", "Show.S02E01.mkv"), sorted)
    }

    @Test
    fun `next episode skips subtitles and images`() {
        assertEquals("Episode 9.mp4", Episodes.neighbor(folder, "Episode 2.mkv", +1))
        assertEquals("Episode 10.mkv", Episodes.neighbor(folder, "Episode 9.mp4", +1))
    }

    @Test
    fun `previous episode`() {
        assertEquals("Episode 1.mkv", Episodes.neighbor(folder, "Episode 2.mkv", -1))
    }

    @Test
    fun `no neighbours at the edges`() {
        assertNull(Episodes.neighbor(folder, "Episode 10.mkv", +1))
        assertNull(Episodes.neighbor(folder, "Episode 1.mkv", -1))
    }

    @Test
    fun `case insensitive like on Windows`() {
        assertEquals("Episode 9.mp4", Episodes.neighbor(folder, "EPISODE 2.MKV", +1))
    }

    @Test
    fun `unknown file returns null`() {
        assertNull(Episodes.neighbor(folder, "Does not exist.mkv", +1))
    }

    @Test
    fun `other extensions count if the current file has them`() {
        val audio = listOf("Episode 1.wav", "Episode 10.wav", "Episode 2.wav")
        assertEquals("Episode 10.wav", Episodes.neighbor(audio, "Episode 2.wav", +1))
    }

    @Test
    fun `display title`() {
        assertEquals("Show Name S01E02 1080p", Episodes.displayTitle("Show.Name.S01E02.1080p.mkv"))
        assertEquals("Dr. House - 1x02", Episodes.displayTitle("Dr. House - 1x02.mkv"))
        assertEquals("Episode 2", Episodes.displayTitle("Episode 2.mkv"))
    }
}

class VolumeTest {

    @Test
    fun `100 percent is 256`() {
        assertEquals(256, Volume.fromPercent(100))
        assertEquals(100, Volume.toPercent(256))
    }

    @Test
    fun `steps snap to 5 percent`() {
        assertEquals(65, Volume.toPercent(Volume.step(Volume.fromPercent(62), +1)))
        assertEquals(60, Volume.toPercent(Volume.step(Volume.fromPercent(62), -1)))
        assertEquals(105, Volume.toPercent(Volume.step(256, +1)))
        assertEquals(95, Volume.toPercent(Volume.step(256, -1)))
    }

    @Test
    fun `limits`() {
        assertEquals(0, Volume.step(0, -1))
        assertEquals(Volume.MAX_PERCENT, Volume.toPercent(Volume.step(Volume.fromPercent(200), +1)))
    }

    @Test
    fun `repeated steps add up cleanly`() {
        var raw = 256
        repeat(4) { raw = Volume.step(raw, -1) }
        assertEquals(80, Volume.toPercent(raw))
    }
}
