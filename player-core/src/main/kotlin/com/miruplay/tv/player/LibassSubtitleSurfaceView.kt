package com.miruplay.tv.player

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import com.miruplay.tv.core.common.logging.MiruLog
import `is`.xyz.mpv.subtitle.NativeAssRenderer

class LibassSubtitleSurfaceView(context: Context) : SurfaceView(context), SurfaceHolder.Callback {
    private var session: LibassSubtitleSession? = null
    private var clearedWidth = 0
    private var clearedHeight = 0
    private var steppedDownFromOnTop = false
    private var surfaceSizeCapped = false

    init {
        applySubtitleSurfaceZOrder(subtitleSurfaceZOrder(NativeAssRenderer.isAvailable()))
        holder.setFormat(PixelFormat.TRANSLUCENT)
        holder.addCallback(this)
        setBackgroundColor(Color.TRANSPARENT)
        isClickable = false
        isFocusable = false
        isFocusableInTouchMode = false
    }

    fun bind(newSession: LibassSubtitleSession?) {
        if (session === newSession) {
            bindCurrentSurface()
            return
        }
        unbind()
        session = newSession
        bindCurrentSurface()
    }

    fun unbind() {
        val surface: Surface? = holder.surface
        session?.unbindSurface(surface)
        session = null
    }

    override fun surfaceCreated(holder: SurfaceHolder) {
        val frame = holder.surfaceFrame
        MiruLog.i(
            "IjkSubtitleOverlay",
            "Overlay surface created",
            mapOf(
                "size" to if (frame != null) "${frame.width()}x${frame.height()}" else "unknown",
                "parent" to parent?.javaClass?.simpleName.orEmpty(),
                "session" to (session != null).toString(),
                "z_order" to subtitleSurfaceZOrder(NativeAssRenderer.isAvailable()).name,
            ),
        )
        bindCurrentSurface()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        // A 4K subtitle overlay quadruples every full-surface repaint (the compositor
        // always repaints the whole transparent layer). Subtitle glyphs are low
        // frequency content, so the buffer is capped instead and the display scales
        // it: identical cost to a 1080p screen, no visible softness for text.
        if (!surfaceSizeCapped) {
            val capped = cappedSubtitleSurfaceSize(width, height)
            if (capped.first != width || capped.second != height) {
                // One shot: a device that ignores setFixedSize must not re-enter.
                surfaceSizeCapped = true
                holder.setFixedSize(capped.first, capped.second)
                return
            }
        }
        val surface: Surface? = holder.surface
        if (surface?.isValid == true && shouldClearSubtitleSurface(clearedWidth, clearedHeight, width, height)) {
            when (val cleared = NativeAssRenderer.clearTransparentSurface(surface, width, height)) {
                NativeAssRenderer.CLEAR_OK -> {
                    clearedWidth = width
                    clearedHeight = height
                }
                NativeAssRenderer.CLEAR_OPAQUE -> {
                    // An opaque on-top layer would paint black over the picture. Step down
                    // once: changing z-order can recreate the surface, and doing it again
                    // would loop.
                    if (!steppedDownFromOnTop) {
                        steppedDownFromOnTop = true
                        applySubtitleSurfaceZOrder(
                            subtitleZOrderAfterClear(SubtitleSurfaceZOrder.ON_TOP, cleared),
                        )
                    }
                    clearedWidth = width
                    clearedHeight = height
                }
            }
        }
        if (surface?.isValid == true && width > 0 && height > 0) {
            session?.bindSurface(surface, width, height)
        }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        clearedWidth = 0
        clearedHeight = 0
        val surface: Surface? = holder.surface
        session?.unbindSurface(surface)
    }

    private fun bindCurrentSurface() {
        val surface: Surface? = holder.surface
        val frame = holder.surfaceFrame
        if (surface?.isValid == true && frame != null && frame.width() > 0 && frame.height() > 0) {
            session?.bindSurface(surface, frame.width(), frame.height())
        }
    }

    private fun applySubtitleSurfaceZOrder(order: SubtitleSurfaceZOrder) {
        when (order) {
            SubtitleSurfaceZOrder.ON_TOP -> {
                setZOrderMediaOverlay(false)
                setZOrderOnTop(true)
            }
            SubtitleSurfaceZOrder.MEDIA_OVERLAY -> {
                setZOrderOnTop(false)
                setZOrderMediaOverlay(true)
            }
        }
    }
}

/**
 * Hardware video on Android TV is composited above the app window. A media-overlay
 * surface sits under that plane, so libass pixels never become visible. On-top puts
 * the translucent subtitle buffer above the video plane. Without libass there is
 * nothing to draw, and an on-top surface would only risk covering the picture.
 */
internal enum class SubtitleSurfaceZOrder { ON_TOP, MEDIA_OVERLAY }

internal fun subtitleSurfaceZOrder(nativeAssAvailable: Boolean): SubtitleSurfaceZOrder =
    if (nativeAssAvailable) SubtitleSurfaceZOrder.ON_TOP else SubtitleSurfaceZOrder.MEDIA_OVERLAY

internal fun subtitleZOrderAfterClear(
    requested: SubtitleSurfaceZOrder,
    clearResult: Int,
): SubtitleSurfaceZOrder = when {
    requested == SubtitleSurfaceZOrder.ON_TOP && clearResult == NativeAssRenderer.CLEAR_OPAQUE ->
        SubtitleSurfaceZOrder.MEDIA_OVERLAY
    else -> requested
}

internal fun shouldClearSubtitleSurface(
    clearedWidth: Int,
    clearedHeight: Int,
    width: Int,
    height: Int,
): Boolean = width > 0 && height > 0 && (clearedWidth != width || clearedHeight != height)

/** Largest subtitle buffer that keeps one full repaint inside a 60Hz budget. */
internal const val SUBTITLE_SURFACE_MAX_WIDTH = 1920
internal const val SUBTITLE_SURFACE_MAX_HEIGHT = 1080

/**
 * Cap the subtitle surface at 1080p and let the compositor scale it up. Returns
 * [width] x [height] unchanged when it already fits.
 */
internal fun cappedSubtitleSurfaceSize(
    width: Int,
    height: Int,
    maxWidth: Int = SUBTITLE_SURFACE_MAX_WIDTH,
    maxHeight: Int = SUBTITLE_SURFACE_MAX_HEIGHT,
): Pair<Int, Int> {
    if (width <= 0 || height <= 0) return width to height
    if (width <= maxWidth && height <= maxHeight) return width to height
    val scale = minOf(
        maxWidth.toDouble() / width,
        maxHeight.toDouble() / height,
    )
    val scaledWidth = ((width * scale).toInt() / 2) * 2
    val scaledHeight = ((height * scale).toInt() / 2) * 2
    return scaledWidth.coerceAtLeast(2) to scaledHeight.coerceAtLeast(2)
}
