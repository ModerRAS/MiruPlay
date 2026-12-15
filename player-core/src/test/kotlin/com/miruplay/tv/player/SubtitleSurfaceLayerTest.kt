package com.miruplay.tv.player

import `is`.xyz.mpv.subtitle.NativeAssRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleSurfaceLayerTest {
    @Test
    fun `libass overlay is placed above the window`() {
        assertEquals(
            SubtitleSurfaceZOrder.ON_TOP,
            subtitleSurfaceZOrder(nativeAssAvailable = true),
        )
    }

    @Test
    fun `missing libass keeps the overlay under the window`() {
        assertEquals(
            SubtitleSurfaceZOrder.MEDIA_OVERLAY,
            subtitleSurfaceZOrder(nativeAssAvailable = false),
        )
    }

    @Test
    fun `opaque buffer steps an on-top overlay back under the window`() {
        assertEquals(
            SubtitleSurfaceZOrder.MEDIA_OVERLAY,
            subtitleZOrderAfterClear(
                SubtitleSurfaceZOrder.ON_TOP,
                NativeAssRenderer.CLEAR_OPAQUE,
            ),
        )
    }

    @Test
    fun `failed clear keeps the requested overlay layer`() {
        assertEquals(
            SubtitleSurfaceZOrder.ON_TOP,
            subtitleZOrderAfterClear(
                SubtitleSurfaceZOrder.ON_TOP,
                NativeAssRenderer.CLEAR_FAILED,
            ),
        )
    }

    @Test
    fun `subtitle buffer stays at the requested size up to 1080p`() {
        assertEquals(1920 to 1080, cappedSubtitleSurfaceSize(1920, 1080))
        assertEquals(1280 to 720, cappedSubtitleSurfaceSize(1280, 720))
    }

    @Test
    fun `subtitle buffer is capped at 1080p for larger surfaces`() {
        assertEquals(1920 to 1080, cappedSubtitleSurfaceSize(3840, 2160))
        assertEquals(1920 to 1080, cappedSubtitleSurfaceSize(7680, 4320))
        assertEquals(1920 to 1080, cappedSubtitleSurfaceSize(2560, 1440))
    }

    @Test
    fun `capped subtitle buffer keeps the source aspect ratio`() {
        assertEquals(1728 to 1080, cappedSubtitleSurfaceSize(3840, 2400))
        assertEquals(1440 to 1080, cappedSubtitleSurfaceSize(2560, 1920))
    }

    @Test
    fun `transparent clear runs once for each surface size`() {
        assertTrue(shouldClearSubtitleSurface(0, 0, 1920, 1080))
        assertFalse(shouldClearSubtitleSurface(1920, 1080, 1920, 1080))
        assertTrue(shouldClearSubtitleSurface(1920, 1080, 1280, 720))
        assertFalse(shouldClearSubtitleSurface(0, 0, 0, 1080))
    }
}
