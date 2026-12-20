package org.videolan.vlc.highlights

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.videolan.vlc.gui.video.highlights.Highlights
import org.videolan.vlc.gui.video.highlights.TimeRange

class HighlightsTest {

    @Test
    fun parseValidFile() {
        val text = """
            version: 1

            highlights:
              - start: 1m18s
                end: 2m28s
              - start: 1m18s
        """.trimIndent()
        val result = Highlights.parse(text)
        assertEquals(2, result?.size)
        assertEquals(78_000L, result!![0].startMs)
        assertEquals(148_000L, result[0].endMs)
        assertTrue(result[0].isSegment)
        assertEquals(78_000L, result[1].startMs)
        assertNull(result[1].endMs)
    }

    @Test
    fun parseTimestamps() {
        assertEquals(3_661_000L, Highlights.parseTimestamp("1h1m1s"))
        assertEquals(78_000L, Highlights.parseTimestamp("1m18s"))
        assertEquals(60_000L, Highlights.parseTimestamp("1m"))
        assertEquals(3_000L, Highlights.parseTimestamp("3s"))
        assertEquals(3_600_000L, Highlights.parseTimestamp("1h"))
        assertEquals(3_661_000L, Highlights.parseTimestamp("1H1M1S"))
        assertNull(Highlights.parseTimestamp("1m1.5s"))
        assertNull(Highlights.parseTimestamp("1s1m"))
        assertNull(Highlights.parseTimestamp(""))
        assertNull(Highlights.parseTimestamp("abc"))
    }

    @Test
    fun badVersionOrMissingSectionIsInvalid() {
        assertNull(Highlights.parse("version: 2\nhighlights:\n  - start: 1s"))
        assertNull(Highlights.parse("highlights:\n  - start: 1s"))
        assertNull(Highlights.parse("version: 1\n"))
    }

    @Test
    fun badEntryIsSkippedIndividually() {
        val text = """
            version: 1
            highlights:
              - start: 10s
                end: 5s
              - start: bad
              - start: 20s
                end: 30s
              - start: 40s
        """.trimIndent()
        val result = Highlights.parse(text)
        assertEquals(2, result?.size)
        assertEquals(20_000L, result!![0].startMs)
        assertEquals(40_000L, result[1].startMs)
    }

    @Test
    fun pointEndResolution() {
        val items = Highlights.parse(
            """
            version: 1
            highlights:
              - start: 10s
                end: 20s
              - start: 30s
              - start: 50s
            """.trimIndent()
        )!!
        val resolved = Highlights.resolve(items, 60_000L)
        assertEquals(20_000L, resolved[0].endMs)
        assertEquals(50_000L, resolved[1].endMs) // point ends at next start
        assertEquals(60_000L, resolved[2].endMs) // last point ends at media end
    }

    @Test
    fun mergeRanges() {
        val items = Highlights.parse(
            """
            version: 1
            highlights:
              - start: 10s
                end: 25s
              - start: 20s
                end: 30s
              - start: 30s
              - start: 50s
                end: 55s
            """.trimIndent()
        )!!
        val ranges = Highlights.mergeRanges(items, 60_000L)
        assertEquals(listOf(TimeRange(10_000L, 55_000L)), ranges)
    }

    @Test
    fun remoteUrlDerivation() {
        assertEquals("http://xxxx.com/video.highlights.yaml", Highlights.remoteUrlFor("http://xxxx.com/video.mp4"))
        assertEquals("http://xxxx.com/video.highlights.yaml?token=xyz", Highlights.remoteUrlFor("http://xxxx.com/video.mp4?token=xyz"))
        assertEquals("https://host/path/a.b.highlights.yaml", Highlights.remoteUrlFor("https://host/path/a.b.MKV#title"))
        assertNull(Highlights.remoteUrlFor("http://xxxx.com/video.m3u8"))
        assertNull(Highlights.remoteUrlFor("http://xxxx.com/stream?id=1"))
        assertNull(Highlights.remoteUrlFor("smb://host/video.mp4"))
        assertNull(Highlights.remoteUrlFor("http://xxxx.com/video.ts"))
    }
}
