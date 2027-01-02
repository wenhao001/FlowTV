package tv.flowlight.android

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.Future

internal class GuideView(context: Context, shared:GuideView?=null) : View(context) {
    var onProgramme:((String,String)->Unit)?=null
    private fun publish(){
        val update=onProgramme?:return
        val at=System.currentTimeMillis()+shift*half
        val schedule=schedules.getOrNull(selected)
        val show=schedule?.shows?.firstOrNull{at in it.start until it.end}
        val next=schedule?.shows?.firstOrNull{it.start>at}
        update(show?.let{format(it.start)+" – "+format(it.end)+"    "+it.title}?:schedule?.status?:"正在加载节目单…",
            next?.let{"接下来    "+format(it.start)+"    "+it.title}.orEmpty())
    }
    private val visibleRows=if(shared==null)3 else 7
    private val ownsWorker=shared==null
    private val guide:GuideData = shared?.guide ?: GuideData()
    private val worker:java.util.concurrent.ExecutorService = shared?.worker ?: Executors.newSingleThreadExecutor()
    private val clock = SimpleDateFormat("HH:mm", Locale.ROOT)
    private val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val density = resources.displayMetrics.density
    private val white = TvStyle.primary
    private val muted = TvStyle.secondary
    private val mint = TvStyle.accent
    private val ink = TvStyle.canvas
    private var task: Future<*>? = null
    private var source: Source? = null
    private var items = emptyList<Entry>()
    private var schedules = emptyArray<Schedule?>()
    @Volatile private var ticket = 0
    private var selected = 0
    private var shift = 0
    private val half = 1800000L
    private fun format(t:Long) = clock.format(Date(t))
    private val tick = object:Runnable {
        override fun run() {
            if (isShown) { fetch(); postDelayed(this,60000) }
        }
    }
    private val request = Runnable { fetch() }

    fun bind(src:Source, channels:List<Entry>, index:Int) {
        if (channels.isEmpty() || visibility != VISIBLE) return
        val pos = index.coerceIn(channels.indices)
        val start = (pos-visibleRows/2).coerceIn(0,maxOf(0,channels.size-visibleRows))
        selected = pos-start
        val next = channels.subList(start,minOf(start+visibleRows,channels.size)).toList()
        if (source === src && items == next) { publish();invalidate(); return }
        ticket++
        val kept=if(source===src)items.zip(schedules.toList()).toMap() else emptyMap()
        source = src
        items = next
        schedules = Array(next.size){guide.cached(src,next[it])?:kept[next[it]]}
        publish()
        invalidate()
        removeCallbacks(request)
        removeCallbacks(tick)
        postDelayed(request,130)
        postDelayed(tick,60000)
    }
    private fun fetch(force:Boolean=false) {
        val src = source ?: return
        val snapshot = items
        val token = ++ticket
        task?.cancel(false)
        val order = snapshot.indices.sortedBy { kotlin.math.abs(it-selected) }
        task = worker.submit {
            for (i in order) {
                if (token != ticket || Thread.currentThread().isInterrupted) break
                val result = guide.get(src,snapshot[i],force && i==order.first())
                post {
                    val at=if(token==ticket)i else if(source===src)items.indexOf(snapshot[i]) else -1
                    if(at in schedules.indices){
                        schedules[at] = result
                        if(at==selected)publish()
                        invalidate()
                    }
                }
            }
        }
    }
    fun nowAndNext(src:Source,item:Entry,show:(String)->Unit) {
        fun present(list:List<Broadcast>){
            val now=System.currentTimeMillis()
            val playing=list.firstOrNull { now in it.start until it.end }
            val next=list.firstOrNull { it.start>now }
            val text=listOfNotNull(playing?.title,next?.let { "接下来  "+it.title }).joinToString("    ·    ")
            if(text.isNotBlank())show(text)
        }
        val cached=guide.cached(src,item)
        if(cached!=null)present(cached.shows) else worker.submit {
            val data=guide.get(src,item).shows
            post{present(data)}
        }
    }
    fun forward() {
        if(schedules.getOrNull(selected)?.status=="指南加载失败") {
            schedules[selected]=null
            invalidate()
            fetch(true)
            return
        }
        shift = minOf(5,shift+1); publish();invalidate() }
    fun rewind():Boolean {
        if (shift==0) return false
        shift--
        invalidate()
        return true
    }
    fun resetTime():Boolean {
        val changed = shift!=0
        shift=0
        invalidate()
        return changed
    }
    fun clear() {
        ticket++
        task?.cancel(false)
        removeCallbacks(request)
        removeCallbacks(tick)
        items = emptyList()
        source = null
        resetTime()
    }
    fun release() { clear(); if(ownsWorker)worker.shutdownNow() }

    fun rowAt(y:Float)=hit(y)?.let{items.indexOf(it)-selected}
    fun hit(y:Float):Entry? {
        val h=(height-50*density)/visibleRows
        if(y<24*density || h<=0)return null
        return items.getOrNull(((y-24*density)/h).toInt())
    }
    override fun onDraw(canvas: Canvas) {
        val d = density
        val now = System.currentTimeMillis()
        val start = now/half*half + shift*half
        val end = start+3*half
        val left = width*.25f
        val col = (width-left)/3f
        fun x(t:Long) = left + (t-start).toFloat()/half*col
        fun label(s:String,l:Float,y:Float,w:Float,color:Int,size:Float=13f) {
            if (w<7*d) return
            paint.typeface=if(color==ink || color==mint) TvStyle.medium else android.graphics.Typeface.DEFAULT
            paint.textSize = size*d*(if(width>resources.displayMetrics.widthPixels*.8f)1.18f else 1f)
            paint.color = color
            canvas.drawText(TextUtils.ellipsize(s,paint,w,TextUtils.TruncateAt.END).toString(),l,y,paint)
        }
        val row = (height-50*d)/visibleRows
        val head = 24*d
        label(if(visibleRows>3)"频道" else "节目指南  ›",5*d,17*d,left,mint,14f)
        repeat(3){ k -> label(format(start+k*half),left+k*col+5*d,16*d,col-6*d,muted) }
        var summary = ""
        var count = 0
        items.forEachIndexed { i, item ->
            val y = head+row*i
            val base = y+row/2+4*d
            paint.color=if(i==selected)mint else 0x16ffffff
            canvas.drawRoundRect(0f,y,left-3*d,y+row-2*d,5*d,5*d,paint)
            label(item.title,5*d,base,left-10*d,if(i==selected) ink else white,13f)
            val schedule = schedules[i]
            val shown = schedule?.shows.orEmpty().filter { it.end>start && it.start<end }
            count += shown.size
            paint.color=if(i==selected)0x48a9c8ef else 0x16ffffff
            canvas.drawRoundRect(left,y,width.toFloat(),y+row-2*d,4*d,4*d,paint)
            if(shown.isEmpty()) label(schedule?.status ?: "正在加载…",left+6*d,base,width-left-10*d,muted)
            for (show in shown) {
                val a = x(maxOf(start,show.start))
                val b = x(minOf(end,show.end))
                val playing = now in show.start until show.end
                val focus = i==selected && maxOf(start,now) in show.start until show.end
                if (focus) summary = (if(playing) "已播 "+((now-show.start)*100/(show.end-show.start))+"%   " else "")+format(show.start)+" – "+format(show.end)+"   "+show.title
                if (b-a<2*d) continue
                paint.color = if (focus) mint else if (playing) TvStyle.active else 0x323c577c
                canvas.drawRoundRect(a,y,b-d,y+row-2*d,4*d,4*d,paint)
                label(show.title,a+5*d,base,b-a-9*d,if(focus) ink else white,13f)
            }
        }
        if (now in start until end) {
            paint.color=0xffff826f.toInt()
            canvas.drawRect(x(now),head-3*d,x(now)+1.6f*d,head+row*visibleRows,paint)
        }
        val current=schedules.getOrNull(selected)
        if(current?.status=="指南加载失败") summary=(if(current.shows.isEmpty()) "加载失败" else "上次更新 "+format(current.updated))+"    → 重试"
        label(summary,2*d,height-7*d,width-8*d,white)
        val desc = "节目指南 " + format(start) + " 节目数 " + count + " " + summary +
            " " + schedules.getOrNull(selected)?.takeIf { it.shows.isEmpty() }?.status.orEmpty()
        if (contentDescription != desc) contentDescription = desc
    }
}
