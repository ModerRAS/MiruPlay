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

    init {
        // Never setZOrderOnTop. A fullscreen translucent panel above the window
        // forces SurfaceFlinger to client-composite the video, and Amlogic then
        // drops to single-digit fps. Media overlay keeps the hardware video plane.
        setZOrderMediaOverlay(true)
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
                "z_order" to subtitleSurfaceZOrder().name,
            ),
        )
        bindCurrentSurface()
    }

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        val surface: Surface? = holder.surface
        if (surface?.isValid == true && shouldClearSubtitleSurface(clearedWidth, clearedHeight, width, height)) {
            when (NativeAssRenderer.clearTransparentSurface(surface, width, height)) {
                NativeAssRenderer.CLEAR_OK,
                NativeAssRenderer.CLEAR_OPAQUE,
                -> {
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

}

/**
 * The subtitle surface stays on the media-overlay sublayer. Putting it on top of
 * the window disables the hardware video plane for the whole playback.
 */
internal enum class SubtitleSurfaceZOrder { ON_TOP, MEDIA_OVERLAY }

internal fun subtitleSurfaceZOrder(): SubtitleSurfaceZOrder = SubtitleSurfaceZOrder.MEDIA_OVERLAY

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
