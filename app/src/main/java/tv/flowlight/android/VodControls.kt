package tv.flowlight.android

import android.app.AlertDialog
import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.view.*
import android.widget.*
import androidx.media3.common.C
import androidx.media3.exoplayer.ExoPlayer
import java.util.Locale

internal class VodControls(c:Context,private val window:()->Unit,
    private val changeDecoder:()->Unit,private val decoder:()->String,
    private val saveVolume:(Int)->Unit):LinearLayout(c){
    var pickTrack:(Boolean)->Unit={}
    var favorite:()->Boolean={false}
    var toggle:()->Unit={}
    var stopPlayback:()->Unit={}
    var episode:()->Unit={}
    var seriesName:()->String={""}
    var sourceName:()->String={""}
    var episodeAvailable:()->Boolean={false}
    private var player:ExoPlayer?=null
    private var selected=1
    private var seeking=false
    private var starred=false
    private val title=copyLine("",42,true)
    private val subtitle=copyLine("",21).apply{alpha=.8f}
    private val elapsed=copyLine("",20)
    private val remaining=copyLine("",20).apply{gravity=Gravity.END or Gravity.CENTER_VERTICAL}
    private val strip=LinearLayout(c).apply{gravity=Gravity.CENTER_VERTICAL;clipChildren=false}
    private val actions=mutableListOf<String>()
    private val tip=copyLine("",19).apply{gravity=Gravity.CENTER}
    private val rail=object:View(c){
        val paint=Paint(Paint.ANTI_ALIAS_FLAG)
        override fun onDraw(canvas:Canvas){
            val p=player?:return
            val x=width*(p.currentPosition.toFloat()/p.duration.coerceAtLeast(1)).coerceIn(0f,1f)
            val y=height*.5f;val r=px(if(seeking)7 else 4).toFloat()
            paint.color=0x66ffffff
            canvas.drawRoundRect(0f,y-r,width.toFloat(),y+r,r,r,paint)
            paint.color=Color.WHITE
            if(p.duration>0)canvas.drawRoundRect(0f,y-r,x,y+r,r,r,paint)
            if(seeking)canvas.drawCircle(x,y,px(12).toFloat(),paint)
        }
    }
    private val hide=Runnable{dismiss()}
    private fun time(ms:Long):String{
        val n=ms.coerceAtLeast(0)/1000
        return if(n>=3600)String.format(Locale.ROOT,"%d:%02d:%02d",n/3600,n/60%60,n%60)
            else String.format(Locale.ROOT,"%02d:%02d",n/60,n%60)
    }
    private val refresh=object:Runnable{
        override fun run(){
            val p=player?:return
            if(visibility!=VISIBLE)return
            elapsed.text=time(p.currentPosition)
            remaining.text=if(p.duration>0)"−"+time(p.duration-p.currentPosition) else ""
            rail.invalidate()
            actions.forEachIndexed{i,k->
                val b=strip.getChildAt(i)
                if(b is Orb)b.invalidate()
                if(b is TextView)b.text=when(k){
                    "字幕"->"字幕  "+(p.currentTracks.groups.firstOrNull{it.type==C.TRACK_TYPE_TEXT && it.isSelected}?.let{
                        it.getTrackFormat((0 until it.length).firstOrNull{n->it.isTrackSelected(n)}?:0).language?:"开启"
                    }?:"关闭")
                    "清晰度"->"清晰度  "+if(p.trackSelectionParameters.overrides.keys.any{it.type==C.TRACK_TYPE_VIDEO})
                        p.videoFormat?.height?.let{"$it"+"p"}?:"自动" else "自动"
                    else->"解码  "+decoder().substringBefore(" · ")
                }
            }
            postDelayed(this,400)
        }
    }
    init{
        visibility=GONE;orientation=VERTICAL;clipChildren=false;clipToPadding=false
        setPadding(px(78),px(175),px(78),px(40))
        background=GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,intArrayOf(0,0x9e040509.toInt(),0xf5050608.toInt()))
        put(title,-1,56);put(subtitle,-1,39)
        put(rail,-1,36,0,13)
        rail.setOnTouchListener{v,e->
            val p=player
            if(p!=null && e.action==MotionEvent.ACTION_UP && p.duration>0 && p.isCurrentMediaItemSeekable){
                p.seekTo((p.duration*(e.x/v.width).coerceIn(0f,1f)).toLong());reveal()
            };true
        }
        val times=LinearLayout(c)
        times.addView(elapsed,LayoutParams(0,-1,1f));times.addView(remaining,LayoutParams(0,-1,1f))
        put(times,-1,29);put(strip,-1,96,0,9)
        put(tip,180,43)
    }
    private inner class Orb(val kind:String):View(this@VodControls.context){
        val brush=Paint(Paint.ANTI_ALIAS_FLAG).apply{strokeCap=Paint.Cap.ROUND;strokeJoin=Paint.Join.ROUND}
        override fun onDraw(canvas:Canvas){
            val size=width*(if(kind=="播放").51f else .46f)
            canvas.translate((width-size)/2,(height-size)/2);canvas.scale(size/24,size/24)
            brush.color=if(isSelected)Color.BLACK else Color.WHITE
            brush.style=Paint.Style.STROKE;brush.strokeWidth=1.8f
            fun path(s:String){androidx.core.graphics.PathParser.createPathFromPathData(s)?.let{canvas.drawPath(it,brush)}}
            when(kind){
                "播放"->{
                    brush.style=Paint.Style.FILL
                    if(player?.playWhenReady==true){canvas.drawRoundRect(5f,4f,10f,20f,1f,1f,brush);canvas.drawRoundRect(14f,4f,19f,20f,1f,1f,brush)}
                    else path("M6 4.7Q6 3 7.5 4l12 7q1.5 1 0 2l-12 7Q6 21 6 19.3Z")
                }
                "选集"->{canvas.drawRoundRect(3f,8f,21f,21f,3f,3f,brush);path("M5 5h14M8 2h8")}
                "收藏"->path(if(starred)"M5 12l5 5L20 7" else "M12 5v14M5 12h14")
                "音量"->path("M3 9h4l5-4v14l-5-4H3zM16 8q4 4 0 8M19 5q7 7 0 14")
                "小窗播放"->{canvas.drawRoundRect(2f,4f,22f,20f,3f,3f,brush);brush.style=Paint.Style.FILL;canvas.drawRoundRect(11f,11f,19f,17f,1f,1f,brush)}
                "停止播放"->{brush.style=Paint.Style.FILL;canvas.drawRoundRect(5f,5f,19f,19f,2f,2f,brush)}
                else->{
                    canvas.save();if(kind=="前进 10 秒")canvas.scale(-1f,1f,12f,12f)
                    path("M9 1L5 5l4 4M5 5h8a8.2 8.2 0 1 1-8.1 9");canvas.restore()
                    brush.style=Paint.Style.FILL;brush.textSize=9f;brush.textAlign=Paint.Align.CENTER;brush.typeface=Typeface.DEFAULT_BOLD
                    canvas.drawText("10",12f,16.8f,brush)
                }
            }
        }
    }
    fun bind(p:ExoPlayer,name:String){
        release();player=p;starred=favorite();selected=1;seeking=false
        val series=seriesName()
        title.text=series.ifBlank{cleanTitle(name)}
        subtitle.text=(if(series.isNotBlank())Regex("""第 *[0-9]+ *集|S[0-9]+ *E[0-9]+""",RegexOption.IGNORE_CASE).find(name)?.value ?: cleanTitle(name).removePrefix(series).trim() else "电影")+"    ·    "+sourceName()
        actions.clear();strip.removeAllViews()
        actions.addAll(listOf("后退 10 秒","播放","前进 10 秒",""))
        if(episodeAvailable())actions.add("选集")
        actions.addAll(listOf("收藏","字幕","清晰度","解码","音量","小窗播放","停止播放"))
        actions.forEachIndexed{i,k->
            if(k.isBlank()){strip.addView(View(context),LayoutParams(0,1,1f));return@forEachIndexed}
            val tune=k in listOf("字幕","清晰度","解码")
            val b=if(tune)copyLine(k,19,true).apply{gravity=Gravity.CENTER;setAutoSizeTextTypeUniformWithConfiguration(px(14),px(19),2,0)} else Orb(k)
            b.contentDescription=k
            b.setOnClickListener{selected=i;seeking=false;activate()}
            if(k=="播放")b.setOnLongClickListener{speed();true}
            val size=if(k=="播放")76 else 63
            strip.put(b,if(tune)if(k=="字幕")145 else 173 else size,if(tune)53 else size,if(i==0)0 else 14)
        }
        reveal()
    }
    fun release(){dismiss();player=null}
    fun dismiss(){removeCallbacks(refresh);removeCallbacks(hide);animate().cancel();visibility=GONE}
    private fun reveal(){
        val p=player?:return
        if(visibility!=VISIBLE){
            visibility=VISIBLE;alpha=0f;translationY=px(20).toFloat()
            animate().alpha(1f).translationY(0f).setDuration(170).setInterpolator(tvEase).start()
        }
        actions.forEachIndexed{i,k->
            if(k.isEmpty())return@forEachIndexed
            val b=strip.getChildAt(i);val on=!seeking && selected==i
            b.isSelected=on
            b.background=glass(if(on)Color.WHITE else 0x30ffffff,55,0x44ffffff)
            if(b is TextView)b.setTextColor(if(on)Color.BLACK else Color.WHITE)
            b.animate().scaleX(if(on)1.07f else 1f).scaleY(if(on)1.07f else 1f).setDuration(120).start()
        }
        val k=actions[selected]
        tip.text=when(k){"播放"->if(p.playWhenReady)"暂停" else "播放";"收藏"->if(starred)"已收藏" else "加入收藏";else->k}
        tip.visibility=if(seeking||strip.getChildAt(selected) is TextView)INVISIBLE else VISIBLE
        post{strip.getChildAt(selected)?.let{tip.translationX=(it.x+it.width/2-tip.width/2).coerceIn(-px(50).toFloat(),maxOf(0,strip.width-tip.width+px(50)).toFloat())}}
        removeCallbacks(refresh);refresh.run();removeCallbacks(hide)
        if(p.playWhenReady)postDelayed(hide,4800)
    }
    private fun seek(delta:Int){
        val p=player?:return
        if(p.isCurrentMediaItemSeekable)p.seekTo((p.currentPosition+delta*10000L).coerceIn(0L,p.duration.takeIf{it>0}?:Long.MAX_VALUE))
        else Toast.makeText(context,"当前片源暂不支持快进快退",Toast.LENGTH_SHORT).show()
    }
    private fun speed(){
        val p=player?:return
        val rates=listOf(.5f,.75f,1f,1.25f,1.5f,2f)
        AlertDialog.Builder(context,android.R.style.Theme_Material_Dialog_Alert).setTitle("播放速度")
            .setSingleChoiceItems(rates.map{"$it ×"}.toTypedArray(),rates.indexOf(p.playbackParameters.speed)){d,i->
                d.dismiss();if(p===player)p.setPlaybackSpeed(rates[i])
            }.show()
    }
    private fun activate(){
        val p=player?:return
        when(actions[selected]){
            "后退 10 秒"->seek(-1)
            "播放"->p.playWhenReady=!p.playWhenReady
            "前进 10 秒"->seek(1)
            "收藏"->{toggle();starred=favorite()}
            "字幕"->pickTrack(true)
            "清晰度"->pickTrack(false)
            "解码"->changeDecoder()
            "选集"->{episode();return}
            "小窗播放"->{window();return}
            "停止播放"->{stopPlayback();return}
            "音量"->AlertDialog.Builder(context,android.R.style.Theme_Material_Dialog_Alert).setTitle("播放音量")
                .setSingleChoiceItems((0..20).map{if(it==0)"静音" else (it*5).toString()+"%"}.toTypedArray(),(p.volume*20).toInt()){d,i->
                    d.dismiss();if(p===player){p.volume=i/20f;saveVolume(i*5)}
                }.show()
        }
        reveal()
    }
    fun key(e:KeyEvent):Boolean{
        val p=player?:return false
        val k=e.keyCode
        val shown=visibility==VISIBLE
        if(k==KeyEvent.KEYCODE_BACK){
            if(!shown)return false
            if(e.action==KeyEvent.ACTION_UP){if(seeking){seeking=false;reveal()}else dismiss()};return true
        }
        if(k !in listOf(19,20,21,22,23,66,160,85,126,127,89,90,82))return false
        if(e.action!=KeyEvent.ACTION_DOWN)return true
        if(!shown){selected=1;seeking=false}
        when(k){
            19->seeking=true
            20->seeking=false
            21,22->{
                val step=if(k==21)-1 else 1
                if(seeking||!shown)seek(step) else{
                    var i=(selected+step).coerceIn(actions.indices)
                    if(actions[i].isEmpty())i+=step
                    selected=i
                }
            }
            82->speed()
            89,90->seek(if(k==89)-1 else 1)
            126->p.play()
            127->p.pause()
            85->if(e.repeatCount==0)p.playWhenReady=!p.playWhenReady
            else->if(!shown||seeking)seeking=false else if(e.repeatCount==0){activate();return true}
        }
        reveal();return true
    }
}
