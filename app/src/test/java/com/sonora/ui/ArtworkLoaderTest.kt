package com.sonora.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ArtworkLoaderTest {

    @Test fun googleWhUrlScalesProportionally() {
        assertEquals(
            "https://lh3.googleusercontent.com/abc=w544-h544-l90-rj",
            ArtworkLoader.upscaledArtworkUrl("https://lh3.googleusercontent.com/abc=w60-h60-l90-rj", 544),
        )
        assertEquals(
            "https://lh3.googleusercontent.com/abc=w800-h453",
            ArtworkLoader.upscaledArtworkUrl("https://lh3.googleusercontent.com/abc=w120-h68", 800),
        )
    }

    @Test fun googleSUrlScales() {
        assertEquals(
            "https://lh3.googleusercontent.com/abc=s544-c",
            ArtworkLoader.upscaledArtworkUrl("https://lh3.googleusercontent.com/abc=s60-c", 544),
        )
    }

    @Test fun ytimgPicksRenditionForTarget() {
        assertEquals(
            "https://i.ytimg.com/vi/dQw4w9WgXcQ/maxresdefault.jpg",
            ArtworkLoader.upscaledArtworkUrl("https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg", 800),
        )
        assertEquals(
            "https://i.ytimg.com/vi/dQw4w9WgXcQ/mqdefault.jpg",
            ArtworkLoader.upscaledArtworkUrl("https://i.ytimg.com/vi/dQw4w9WgXcQ/default.jpg", 180),
        )
    }

    @Test fun unknownHostsAndAlreadyLargeAreUnchanged() {
        val other = "https://example.com/cover.jpg"
        assertEquals(other, ArtworkLoader.upscaledArtworkUrl(other, 600))
        val large = "https://lh3.googleusercontent.com/abc=w1200-h1200"
        assertEquals(large, ArtworkLoader.upscaledArtworkUrl(large, 300))
    }
}
