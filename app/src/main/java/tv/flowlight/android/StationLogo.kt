package tv.flowlight.android

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.widget.ImageView

internal class StationLogo(context:Context):android.widget.ImageView(context) {
    companion object {
        private val cctv=Regex("(?i)^CCTV[- ]?(\\d{1,2})(\\+|PLUS)?")
        private var available:Set<String>?=null
    }
    private val d=resources.displayMetrics.density
    private val ink=Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color=TvStyle.primary
        textAlign=Paint.Align.CENTER
        typeface=TvStyle.medium
        textSize=10f*d
    }
    private var initials=""
    init {
        scaleType=ImageView.ScaleType.FIT_CENTER
        background=GradientDrawable().apply { cornerRadius=5*d;setColor(0xff33485f.toInt()) }
        val pad=(2*d).toInt()
        setPadding(pad,pad,pad,pad)
        importantForAccessibility=IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    var largeTile=false
    fun bind(entry:Entry,source:Source?,loader:PosterLoader) {
        val name=entry.title.substringAfterLast(" - ").trim()
        val match=cctv.find(entry.title.trim())
        val station=match?.let { "CCTV"+it.groupValues[1]+if(it.groupValues[2].isEmpty()) "" else "+" }
        initials=station?.replace("CCTV","C") ?: name.filter { it.isLetterOrDigit() }.take(2).uppercase()
        val files=available ?: context.assets.list("stations").orEmpty().toSet().also { available=it }
        val uri=android.net.Uri.parse(entry.poster)
        val bundled=when {
            station!=null && "$station.png" in files -> "$station.png"
            "$name.png" in files -> "$name.png"
            uri.host in listOf("live.fanmingming.cn","live.fanmingming.com") && uri.lastPathSegment in files -> uri.lastPathSegment
            entry.poster.isBlank() -> listOfNotNull(station,entry.title.trim()).map { "$it.png" }.firstOrNull { it in files }
            else -> null
        }
        if(source!=null) loader.bind(this,source,entry.poster,bundled)
        else { tag=null;setImageDrawable(null) }
        invalidate()
    }
    override fun onDraw(canvas:Canvas) {
        if(drawable==null) canvas.drawText(if(largeTile)"◉" else initials,width/2f,(height-ink.ascent()-ink.descent())/2,ink)
        else super.onDraw(canvas)
    }
}
