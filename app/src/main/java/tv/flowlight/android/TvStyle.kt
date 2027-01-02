package tv.flowlight.android

import android.graphics.Color
import android.graphics.Typeface
import android.widget.TextView

internal object TvStyle {
    val canvas = Color.rgb(18, 21, 32)
    val surface = Color.rgb(39, 43, 54)
    val active = Color.rgb(58, 68, 93)
    val accent = Color.rgb(245, 246, 250)
    val primary = Color.rgb(242, 247, 252)
    val secondary = Color.rgb(182, 202, 222)
    val medium = Typeface.create("sans-serif-medium", Typeface.NORMAL)
}

internal fun TextView.tvType(size:Int) {
    val sp = (size * 0.90f).coerceAtLeast(minOf(size, 11).toFloat())
    includeFontPadding = false
    textSize = sp
    typeface = if (size >= 16) TvStyle.medium else Typeface.DEFAULT
    paint.isFakeBoldText = size >= 20
}
