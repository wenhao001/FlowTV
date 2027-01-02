package tv.flowlight.android

import android.animation.ValueAnimator
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator

internal val tvEase = PathInterpolator(.22f, .75f, .22f, 1f)

// Animate the attached player from its previous visual position. Layout is
// committed once, so SurfaceView need not resize its buffer on every frame.
internal fun View.followPlaybackBounds(column: ViewGroup, row: ViewGroup, player: androidx.media3.ui.PlayerView, playing: () -> Boolean) {
    val last = Rect()
    val next = Rect()
    fun reset() {
        animate().cancel()
        translationX = 0f
        translationY = 0f
        scaleX = 1f
        scaleY = 1f
        column.clipChildren = true
        row.clipChildren = true
        row.clipToPadding = true
    }
    viewTreeObserver.addOnPreDrawListener {
        if (!playing() || !isShown || width == 0 || height == 0) {
            if (!last.isEmpty) reset()
            last.setEmpty()
            return@addOnPreDrawListener true
        }
        next.set(left, top, right, bottom)
        next.offset(column.left, column.top)
        if (next == last) return@addOnPreDrawListener true
        if (!last.isEmpty && ValueAnimator.areAnimatorsEnabled()) {
            val dx = last.exactCenterX() + translationX - next.exactCenterX()
            val dy = last.exactCenterY() + translationY - next.exactCenterY()
            // Compare fitted video widths, not the two letterboxed containers.
            val surface = player.videoSurfaceView
            val aspect = if (surface != null && surface.height > 0 && surface.width > 0)
                surface.width.toFloat() / surface.height else 16f / 9f
            val ratio = scaleX * minOf(last.width().toFloat(), last.height() * aspect) /
                minOf(width.toFloat(), height * aspect)
            animate().cancel()
            row.clipToPadding = false
            row.clipChildren = false
            column.clipChildren = false
            translationX = dx
            translationY = dy
            scaleX = ratio
            scaleY = ratio
            animate().translationX(0f).translationY(0f).scaleX(1f).scaleY(1f)
                .setDuration(if (ratio < 1f) 245L else 210L)
                .setInterpolator(tvEase).withEndAction {
                    column.clipChildren = true
                    row.clipChildren = true
                    row.clipToPadding = true
                }.start()
        } else reset()
        last.set(next)
        true
    }
}
