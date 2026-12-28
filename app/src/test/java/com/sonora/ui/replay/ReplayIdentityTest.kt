package com.sonora.ui.replay

import com.sonora.data.history.ReplayRank
import com.sonora.data.history.ReplaySummary
import com.sonora.data.history.ReplayYear
import org.junit.Assert.*
import org.junit.Test

class ReplayIdentityTest {
    private val photo = "https://example.invalid/avatar"
    private val active = replayIdentity("Local Listener", null, "Kenzo Julian (kenjo)", "Personal", "kenzojulian4423", photo)!!

    @Test fun signedInUsesActiveChannelAndNormalizedHandle() {
        assertEquals("Kenzo Julian (kenjo)", active.name)
        assertEquals("@kenzojulian4423", active.handle)
        assertEquals(photo, active.avatar)
        assertEquals("Kenzo", replayIdentity(null, null, "Personal", "Kenzo")?.name)
        assertNull(replayIdentity(null, null, "Kenzo", handle = "@kenzo")?.handle)
        assertNull(replayIdentity(null, null, "Kenzo", handle = "private@example.invalid")?.handle)
    }

    @Test fun customNameDoesNotLinkAnotherIdentity() {
        assertEquals(ReplayIdentity("Alias", null, "content://photo"),
            replayIdentity(" Alias ", "content://photo", "Kenzo", "Personal", "@real", photo))
    }

    @Test fun localOverrideStaysPrivateWhenSwitchingToAnAccountWithTheSameName() {
        for (name in listOf("Kenzo", "KENZO", "Other")) {
            assertEquals(ReplayIdentity("Kenzo", null, "file:///photos/local.jpg"),
                replayIdentity("Kenzo", "file:///photos/local.jpg", name, handle = "@real", avatar = photo))
        }
        assertEquals(ReplayIdentity("Kenzo", null, null),
            replayIdentity("Kenzo", photo, "Kenzo", handle = "@real", avatar = photo))
        assertEquals("/local photo.jpg", replayIdentity("Kenzo", "/local photo.jpg")?.avatar)
    }

    @Test fun rejectedAliasNeverFallsBackToTheLinkedIdentity() {
        for (alias in listOf("private@example.invalid", "@", "@Personal", "a@b")) {
            assertNull(replayIdentity(alias, "content://photo", "Real name", "Account", "@real", photo))
        }
        assertNull(replayIdentity(null, null, "private@example.invalid", handle = "@real", avatar = photo))
    }

    @Test fun signedInMetadataRejectsPrivateHandlesAndInvalidAvatarSources() {
        for (tag in listOf("@Personal", "Channel", "@NULL", "@local-audiophile", "@name with spaces", "@@name")) {
            assertNull(replayIdentity(null, null, "Kenzo", handle = tag)?.handle)
        }
        for (url in listOf("content://photo", "file:///local", "http://example.invalid", "https://", "https://user@host/path")) {
            assertNull(replayIdentity(null, "content://old", "Kenzo", avatar = url)?.avatar)
        }
        for (url in listOf("content://", "file://host/local", "file:///", "//host/local")) {
            assertNull(replayIdentity("Local", url)?.avatar)
        }
        assertEquals(ReplayIdentity("Kenzo Julian", "@artist", photo),
            replayIdentity(null, null, " Kenzo  Julian ", handle = " artist ", avatar = " $photo "))
    }

    @Test fun noAnonymousPlaceholders() {
        for (name in listOf(null, "  ", "Personal", "NULL", "Local Listener", "Channel")) {
            assertNull(replayIdentity(name, "content://old"))
        }
        assertNull(replayIdentity(null, null, "Personal", "Personal", "@real", photo))
    }

    @Test fun privacyKeepsTheSameBrand() {
        val brand = ReplayYear(2027).signature
        val shown = replayFooter(brand, active, true)
        val hidden = replayFooter(brand, active, false)
        assertEquals(active, shown.identity)
        assertNull(hidden.identity)
        assertEquals(shown.signature, hidden.signature)
        assertEquals("SONORA · REPLAY '27", hidden.signature)
    }

    @Test fun longNamesAndHandlesStayClearOfTheFixedBrand() {
        for (brand in listOf(350f, 450f, 520f, 760f)) {
            val layout = ReplayFooterLayout(brand)
            assertTrue(layout.labelWidth >= 226f)
            val avatarLeft = layout.avatarCenter(4000f) - layout.radius
            assertEquals(layout.brandEnd + 28f, avatarLeft, .01f)
            assertEquals(layout.right, layout.avatarCenter(100f) + layout.radius + 16f + 100f, .01f)
        }
    }

    @Test fun missingOrFailedPhotoUsesInitial() {
        assertEquals("K", active.fallbackInitial(false))
        assertNull(active.fallbackInitial(true))
        assertEquals("K", replayIdentity("kenzo", "")?.fallbackInitial(false))
        assertEquals("🎵", replayIdentity("🎵 Music", null)?.initial)
        assertEquals("星", replayIdentity("@星", null)?.initial)
        assertEquals("É", replayIdentity("élise", null)?.initial)
        assertEquals("?", ReplayIdentity("@  ", null, null).initial)
    }

    @Test fun hubAndShareableStorySlidesCoverEveryPoster() {
        val summary = ReplaySummary(artists = listOf(ReplayRank("Artist", "", 120000, 5, null)))
        val story = (0..7).mapNotNull { summary.storyPoster(it) }
        assertEquals(listOf(Poster.Artist, Poster.Number), story)
        assertEquals(Poster.entries, listOf(Poster.Board, Poster.Collage, Poster.Vibe) + story)
        assertNull(ReplaySummary().storyPoster(3))
        assertEquals(Poster.Number, ReplaySummary().storyPoster(7))
    }

    @Test fun rankedTitlesKeepNamesSizeAndBaselineStep() {
        val names = listOf("A", "B", "C", "Daisy Crown / Empty old City 【".repeat(8), "E")
        val rows = names.mapIndexed(::rankLine)
        assertEquals(names, rows.map { it.name })
        assertEquals(setOf(40), rows.map { it.size }.toSet())
        assertEquals(setOf(384), rows.map { it.width }.toSet())
        assertTrue(rows.zipWithNext().all { (a,b) -> b.baseline - a.baseline == 78 })
    }
}
