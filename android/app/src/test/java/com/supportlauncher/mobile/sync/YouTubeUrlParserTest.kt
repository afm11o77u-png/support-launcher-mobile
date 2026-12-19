package com.supportlauncher.mobile.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YouTubeUrlParserTest {
    @Test
    fun extractsVideoIdFromMobileAndDesktopUrls() {
        assertEquals("dQw4w9WgXcQ", YouTubeUrlParser.extractVideoId("https://m.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", YouTubeUrlParser.extractVideoId("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=42s"))
        assertEquals("dQw4w9WgXcQ", YouTubeUrlParser.extractVideoId("https://youtu.be/dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", YouTubeUrlParser.extractVideoId("https://m.youtube.com/shorts/dQw4w9WgXcQ"))
        assertEquals("dQw4w9WgXcQ", YouTubeUrlParser.extractVideoId("https://www.youtube.com/live/dQw4w9WgXcQ?feature=share"))
        assertEquals("dQw4w9WgXcQ", YouTubeUrlParser.extractVideoId("dQw4w9WgXcQ"))
    }

    @Test
    fun returnsNullForChannelOrNonVideoUrls() {
        assertNull(YouTubeUrlParser.extractVideoId("https://m.youtube.com/@example"))
        assertNull(YouTubeUrlParser.extractVideoId("https://example.com/watch?v=dQw4w9WgXcQ"))
        assertTrue(YouTubeUrlParser.isYouTubeHost("https://m.youtube.com/@example"))
        assertFalse(YouTubeUrlParser.isYouTubeHost("https://example.com/"))
    }

    @Test
    fun buildsMobileResumeUrlAndFormatsPosition() {
        assertEquals(
            "https://m.youtube.com/watch?v=dQw4w9WgXcQ&t=125s",
            YouTubeUrlParser.buildMobileUrl("dQw4w9WgXcQ", 125.9),
        )
        assertEquals("02:05", YouTubeUrlParser.formatPosition(125.4))
        assertEquals("1:01:05", YouTubeUrlParser.formatPosition(3665.0))
    }
}
