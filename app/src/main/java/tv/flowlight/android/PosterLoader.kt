package tv.flowlight.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import android.widget.ImageView
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.Future

internal class PosterLoader {
    var ready:(ImageView)->Unit={}
    private val pool = Executors.newFixedThreadPool(6)
    private val tasks = java.util.WeakHashMap<ImageView,Future<*>>()
    companion object {
        private val cache = object:LruCache<String,Bitmap>(16*1024*1024) {
            override fun sizeOf(key:String, value:Bitmap) = value.byteCount
        }
        private val writes=java.util.concurrent.atomic.AtomicInteger()
    }
    private fun diskFile(view:ImageView,key:String):java.io.File {
        val dir=java.io.File(view.context.cacheDir,"posters-v1")
        dir.mkdirs()
        return java.io.File(dir,java.util.UUID.nameUUIDFromBytes(key.toByteArray()).toString())
    }
    private fun save(file:java.io.File,bitmap:Bitmap) {
        val tmp=java.io.File.createTempFile("img",".tmp",file.parentFile)
        try {
            if(tmp.outputStream().buffered().use {bitmap.compress(Bitmap.CompressFormat.JPEG,87,it)}) tmp.renameTo(file)
        } finally {tmp.delete()}
        if(writes.getAndIncrement()%32==0) {
            var size=0L
            file.parentFile?.listFiles()?.filterNot {it.name.endsWith(".tmp")}?.sortedByDescending {it.lastModified()}?.forEach {
                size+=it.length()
                if(size>64L*1024*1024) it.delete()
            }
        }
    }
    fun bind(view:ImageView, src:Source, url:String, bundled:String?=null) {
        val key=bundled?.let { "stations/$it" } ?: ((if(view is StationLogo) "logo:" else "art:")+src.key+"|"+url)
        if (view.tag==key && (view.drawable!=null || tasks[view]?.isDone==false)) return
        tasks.remove(view)?.cancel(true)
        view.tag = key
        view.setImageDrawable(null)
        if (url.isBlank() && bundled==null) return
        if (bundled==null && !url.startsWith("https://") && !(src.http && url.startsWith("http://"))) {
            android.util.Log.d("FlowPoster",if (url.isBlank()) "Missing" else "Unsupported")
            return
        }
        cache.get(key)?.let { view.setImageBitmap(it); ready(view); return }
        val maxWidth=if(view is StationLogo) 138 else 480
        val maxHeight=if(view is StationLogo) 108 else 720
        tasks[view] = pool.submit {
            val file=if(view is StationLogo || bundled!=null) null else runCatching {diskFile(view,key)}.getOrNull()
            val disk=file?.takeIf {it.isFile}?.let {BitmapFactory.decodeFile(it.path)}
            val image = disk ?: runCatching {
                if (bundled!=null) view.context.assets.open(key).use {
                    BitmapFactory.decodeStream(it,null,BitmapFactory.Options().apply { inSampleSize=4 })
                } else src.read(url.replace(Regex("^https://image[.]tmdb[.]org/t/p/(original|w500|w780)/"),"https://image.tmdb.org/t/p/w342/"),thumbnail=true) { input ->
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(16384)
                    while (true) {
                        if (Thread.currentThread().isInterrupted) throw InterruptedException()
                        val n = input.read(buf)
                        if (n<0) break
                        check(out.size()+n <= 3145728)
                        out.write(buf,0,n)
                    }
                    val bytes = out.toByteArray()
                    val options = BitmapFactory.Options().apply { inSampleSize = 1; inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes,0,bytes.size,options)
                    require(options.outWidth in 1..16000 && options.outHeight in 1..16000)
                    options.inJustDecodeBounds = false
                    while (options.outWidth/options.inSampleSize>maxWidth || options.outHeight/options.inSampleSize>maxHeight)
                        options.inSampleSize *= 2
                    BitmapFactory.decodeByteArray(bytes,0,bytes.size,options)
                }
            }.onFailure {
                if (it !is InterruptedException) android.util.Log.d("FlowPoster",it.javaClass.simpleName)
            }.getOrNull()
            if (image != null && !Thread.currentThread().isInterrupted) {
                cache.put(key,image)
                view.post { if (view.tag==key) {view.setImageBitmap(image); ready(view)} }
                if(file!=null && disk==null) runCatching { save(file,image) }
            }
        }
    }
    fun cancel() { tasks.values.forEach { it.cancel(true) }; tasks.clear() }
    fun close() { cancel(); pool.shutdownNow(); cache.evictAll() }
}
