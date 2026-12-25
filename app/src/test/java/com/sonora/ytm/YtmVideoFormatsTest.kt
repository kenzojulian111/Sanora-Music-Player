package com.sonora.ytm

import androidx.media3.common.MimeTypes
import com.sonora.ytm.YtmStreamResolver.Extracted
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import java.io.IOException

class YtmVideoFormatsTest {
    @Test fun badgesReflectDecodedHeightAndNeverAssumeHd() {
        assertEquals("Auto", videoQualityLabel(null))
        assertEquals("Auto", videoQualityLabel(0))
        assertEquals("Auto", videoQualityLabel(-1))
        assertEquals("FullHD", videoQualityLabel(1080))
        assertEquals("HD", videoQualityLabel(720))
        assertEquals("SD", videoQualityLabel(480))
        assertEquals("SD", videoQualityLabel(360))
        assertEquals("240p", videoQualityLabel(240))
    }

    @Test fun pickerIncludesOnlyReportedOrSelectedHeightsAndDropsStaleChoices() {
        val available = videoHeights(listOf(360, 0, 720, 360, -1), 480)
        assertEquals(listOf(720, 480, 360), available)
        assertEquals(480, selectVideoHeight(480, available))
        assertNull(selectVideoHeight(1080, available))
        assertNull(selectVideoHeight(null, available))
        assertNull(selectVideoHeight(480, videoHeights(emptyList(), null)))
    }

    @Test fun codecOrderAndHardwareRejectionRespectAdvertisedHeights() = runTest {
        assertEquals(listOf(MimeTypes.VIDEO_H264, MimeTypes.VIDEO_VP9, MimeTypes.VIDEO_AV1), preferredVideoMimeTypes)
        val calls = mutableListOf<Int>()
        val avc = stream("avc1.4d401e", 480)
        val result = resolvePlayableVideo(null, { it.videoCodecs!!.startsWith("avc1") }) { limit ->
            calls += limit
            if (limit == 1080) stream("av01.0.08M.08", 1080) else avc
        }
        assertEquals(listOf(1080, 480), calls)
        assertSame(avc, result)
    }

    @Test fun hardwareSupportedVariantUsesChosenCapWithoutAnotherFetch() = runTest {
        val vp9 = stream("vp09.00.31.08", 480)
        val result = resolvePlayableVideo(480, { true }) { limit ->
            assertEquals(480, limit)
            vp9
        }
        assertSame(vp9, result)
    }

    @Test fun unsupportedCodecHasOneBoundedFallbackThenAudioOnly() = runTest {
        val calls = mutableListOf<Int>()
        val result = resolvePlayableVideo(1080, { false }) { limit ->
            calls += limit
            stream("vp9", limit)
        }
        assertNull(result)
        assertEquals(listOf(1080, 480), calls)
    }

    @Test fun cancellationAndHttpFailuresPropagateWithoutAnExtractorRetry() = runTest {
        for (failure in listOf(IOException("403"), IOException("410"), CancellationException())) {
            var calls = 0
            val thrown = runCatching {
                resolvePlayableVideo(720, { true }) { calls++; throw failure }
            }.exceptionOrNull()
            assertSame(failure, thrown)
            assertEquals(1, calls)
        }
    }

    private fun stream(codec: String, height: Int) = Extracted(
        videoId = "id", url = "audio", kbps = 128, mimeType = "audio/webm", clientName = "test",
        profileId = "test", headers = emptyMap(), videoUrl = "video", videoHeight = height,
        videoCodecs = codec, availableVideoHeights = listOf(1080, 480, 360),
    )
}
