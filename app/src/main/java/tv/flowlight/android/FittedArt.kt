package tv.flowlight.android
import android.content.Context
import android.graphics.*
import android.graphics.drawable.BitmapDrawable
import android.widget.ImageView
import kotlin.math.*

/** Fit the whole image. Fill unused space with a low-resolution wash of its own colours. */
internal class FittedArt(c:Context,private val hero:Boolean=false,private val logo:Boolean=false):ImageView(c){
    private val brush=Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var key=0
    private var wash:Bitmap?=null
    override fun onDraw(canvas:Canvas){
        val b=(drawable as? BitmapDrawable)?.bitmap?:return super.onDraw(canvas)
        if(b.isRecycled || width<=0 || height<=0)return
        if(b.generationId!=key){
            key=b.generationId
            wash=Bitmap.createScaledBitmap(b,12,12,true)
        }
        val w=width.toFloat();val h=height.toFloat()
        wash?.let{canvas.drawBitmap(it,null,RectF(0f,0f,w,h),brush)}
        canvas.drawColor(if(logo)0xc4141924.toInt() else 0x88111622.toInt())
        val ratio=min(w/b.width,h/b.height)*(if(logo).74f else 1f)
        val dw=ratio*b.width;val dh=ratio*b.height
        val x=if(hero)(w-dw) else (w-dw)/2
        val y=(h-dh)/2
        val layer=if(hero)canvas.saveLayer(x,y,x+dw,y+dh,null) else 0
        canvas.drawBitmap(b,null,RectF(x,y,x+dw,y+dh),brush)
        if(hero){
            brush.xfermode=PorterDuffXfermode(PorterDuff.Mode.DST_IN)
            brush.shader=LinearGradient(x,0f,x+dw*.33f,0f,Color.TRANSPARENT,Color.WHITE,Shader.TileMode.CLAMP)
            canvas.drawRect(x,y,x+dw,y+dh,brush);brush.shader=null;brush.xfermode=null
            canvas.restoreToCount(layer)
        }
    }
}
