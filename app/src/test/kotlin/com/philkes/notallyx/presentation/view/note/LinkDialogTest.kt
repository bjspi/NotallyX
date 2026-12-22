package com.philkes.notallyx.presentation.view.note

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LinkDialogTest {

    @Test
    fun `finds the video of every kind of YouTube link`() {
        listOf(
                "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
                "https://m.youtube.com/watch?app=desktop&v=dQw4w9WgXcQ&t=10s",
                "https://youtu.be/dQw4w9WgXcQ?si=abc",
                "https://youtube.com/shorts/dQw4w9WgXcQ",
                "https://www.youtube.com/live/dQw4w9WgXcQ",
                "https://www.youtube-nocookie.com/embed/dQw4w9WgXcQ",
                "youtu.be/dQw4w9WgXcQ",
                "http://www.youtu.be/dQw4w9WgXcQ",
                "https://music.youtube.com/watch?v=dQw4w9WgXcQ&list=RD1",
                "https://www.youtube.com/v/dQw4w9WgXcQ",
            )
            .forEach { assertEquals(it, "dQw4w9WgXcQ", youtubeVideoId(it)) }
    }

    @Test
    fun `ignores other links`() {
        listOf(
                "https://www.youtube.com/@channel",
                "https://www.youtube.com/watch?list=PL123",
                "https://example.com/watch?v=dQw4w9WgXcQ",
                "https://example.com/?u=https://youtu.be/dQw4w9WgXcQ",
                "https://youtu.be/tooshort",
            )
            .forEach { assertNull(it, youtubeVideoId(it)) }
    }
}
