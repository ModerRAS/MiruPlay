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
    fun `transparent clear runs once for each surface size`() {
        assertTrue(shouldClearSubtitleSurface(0, 0, 1920, 1080))
        assertFalse(shouldClearSubtitleSurface(1920, 1080, 1920, 1080))
        assertTrue(shouldClearSubtitleSurface(1920, 1080, 1280, 720))
        assertFalse(shouldClearSubtitleSurface(0, 0, 0, 1080))
    }
}
