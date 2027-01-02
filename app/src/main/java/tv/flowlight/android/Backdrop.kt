package tv.flowlight.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.widget.FrameLayout
import android.widget.ImageView

// Reuse decoded artwork. Downsampling keeps the blur inexpensive on TV GPUs.
internal class Backdrop(ctx:Context):FrameLayout(ctx) {
    private val layers=List(2) {
        ImageView(ctx).apply { scaleType=ImageView.ScaleType.CENTER_CROP; alpha=0f }.also {addView(it,-1,-1)}
    }
    private var front=0
    private var current=0
    private var pending:Runnable?=null
    fun reset(){
        pending?.let {removeCallbacks(it)}
        current=0
        layers.forEach { it.animate().cancel(); it.alpha=0f }
    }
    fun follow(view:ImageView){
        pending?.let { removeCallbacks(it) }
        pending=Runnable {
            if(!view.isShown || !isShown) return@Runnable
            val image=(view.drawable as? BitmapDrawable)?.bitmap ?: return@Runnable
            if(current==image.generationId) return@Runnable
            current=image.generationId
            layers[front].animate().alpha(0f).setDuration(420).start()
            front=1-front
            layers[front].apply {
                animate().cancel()
                setImageBitmap(Bitmap.createScaledBitmap(image,24,(24f*image.height/image.width).toInt().coerceIn(8,72),true))
                alpha=0f
                scaleX=1.07f
                scaleY=1.07f
                animate().alpha(.25f).scaleX(1f).scaleY(1f).setDuration(650).start()
            }
        }.also {postDelayed(it,150)}
    }
}
