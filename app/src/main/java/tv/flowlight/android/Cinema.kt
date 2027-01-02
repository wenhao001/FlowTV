package tv.flowlight.android
import android.content.Context
import android.graphics.*
import android.graphics.drawable.GradientDrawable
import android.view.*
import android.widget.*
import android.text.TextUtils

internal fun View.px(n:Int)=(resources.displayMetrics.widthPixels*n/1600f+.5f).toInt()
internal fun View.glass(fill:Int=0x20ffffff,r:Int=40,border:Int=0x20ffffff,line:Int=1)=GradientDrawable().apply{
    cornerRadius=px(r).toFloat();setColor(fill);setStroke(px(line),border)
}
internal fun View.copyLine(t:String,size:Int=21,bold:Boolean=false)=TextView(context).apply{
    text=t;includeFontPadding=false;setTextSize(0,px(size).toFloat());setTextColor(Color.WHITE)
    gravity=Gravity.CENTER_VERTICAL;isSingleLine=true;ellipsize=TextUtils.TruncateAt.END
    if(bold)typeface=Typeface.DEFAULT_BOLD
}
internal fun View.pill(t:String,action:()->Unit)=copyLine(t,21,true).apply{
    gravity=Gravity.CENTER;setPadding(px(23),0,px(23),0);isFocusable=true
    fun paint(on:Boolean){
        setTextColor(if(on)Color.BLACK else Color.WHITE)
        background=glass(if(on) Color.WHITE else 0x20ffffff)
        animate().scaleX(if(on)1.045f else 1f).scaleY(if(on)1.045f else 1f).setDuration(145).start()
    }
    paint(false);setOnFocusChangeListener{_,on->paint(on)};setOnClickListener{action()}
}
internal fun LinearLayout.put(v:View,w:Int,h:Int,gap:Int=0,top:Int=0){
    addView(v,LinearLayout.LayoutParams(if(w>0)px(w) else w,if(h>0)px(h) else h).apply{leftMargin=px(gap);topMargin=px(top)})
}
internal fun View.strip(row:LinearLayout)=HorizontalScrollView(context).apply{
    isHorizontalScrollBarEnabled=false;clipChildren=false;clipToPadding=false
    setPadding(px(68),0,px(64),0);row.clipChildren=false;row.gravity=Gravity.CENTER_VERTICAL
    addView(row,FrameLayout.LayoutParams(-2,-1))
}
internal class FlowMark(c:Context):View(c){
    override fun onDraw(canvas:Canvas){
        val p=Paint(Paint.ANTI_ALIAS_FLAG).apply{
            shader=LinearGradient(0f,0f,width.toFloat(),height.toFloat(),intArrayOf(0xff70ffd1.toInt(),0xff27e6c6.toInt(),0xff4474fe.toInt()),null,Shader.TileMode.CLAMP)
            strokeWidth=width*.185f;style=Paint.Style.STROKE;strokeJoin=Paint.Join.ROUND
        }
        canvas.drawPath(Path().apply{moveTo(width*.14f,height*.12f);lineTo(width*.9f,height*.5f);lineTo(width*.14f,height*.88f);close()},p)
    }
}
internal fun View.shade()=GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,intArrayOf(0x00050910,0x44080a0e,0xff090b11.toInt()))
internal fun cleanTitle(t:String)=t.replace(Regex("""(第 [0-9]+ 集) +\1"""),"$1")
internal fun View.landscape(e:Entry,s:Source,loader:PosterLoader,w:Int,h:Int,live:Boolean,captionBelow:Boolean=false,action:()->Unit)=FrameLayout(context).apply{
    isFocusable=true;clipToOutline=true;setOnClickListener{ action() }
    background=glass(0xff212839.toInt(),19)
    if(live){
        val logo=StationLogo(context).apply{largeTile=true;bind(e,s,loader);background=null}
        addView(logo,FrameLayout.LayoutParams(px((w*.76f).toInt()),px((h*.70f).toInt()),Gravity.CENTER))
    }else{
        val pic=FittedArt(context)
        addView(pic,-1,-1)
        if(e.poster.isNotBlank())loader.bind(pic,s,e.poster)
    }
    if(!captionBelow && !live)addView(View(context).apply{background=shade()},-1,-1)
    if(!captionBelow)addView(copyLine(cleanTitle(e.title),19,true).apply{gravity=Gravity.CENTER;setBackgroundColor(0xc2080a10.toInt());setPadding(px(8),0,px(8),0)},FrameLayout.LayoutParams(-1,px(41),Gravity.BOTTOM))
    if(captionBelow && !live && e.poster.isBlank())addView(copyLine("▷",50).apply{gravity=Gravity.CENTER},-1,-1)
    if(live && !captionBelow)addView(copyLine("直播",16,true).apply{background=glass(0xffd32c44.toInt(),6);gravity=Gravity.CENTER},FrameLayout.LayoutParams(px(51),px(30),Gravity.END).apply{topMargin=px(13);rightMargin=px(14)})
    setOnFocusChangeListener{_,on->
        foreground=if(on)glass(Color.TRANSPARENT,19,Color.WHITE,5) else null
        animate().scaleX(if(on)1.04f else 1f).scaleY(if(on)1.04f else 1f).setDuration(145).start()
    }
}
