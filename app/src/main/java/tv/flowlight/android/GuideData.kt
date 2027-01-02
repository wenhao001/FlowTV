package tv.flowlight.android

import android.util.Xml
import org.json.JSONArray
import org.xmlpull.v1.XmlPullParser
import java.io.InputStream
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.zip.GZIPInputStream

internal data class Broadcast(val start: Long, val end: Long, val title: String)
internal data class Schedule(val shows: List<Broadcast>, val status: String = "暂无节目",val updated:Long=System.currentTimeMillis())

internal class GuideData {
    private data class Cached<T>(val value: T, val expires: Long)
    private val short = object : LinkedHashMap<String,Cached<Schedule>>(80,.75f,true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String,Cached<Schedule>>) = size > 80
    }
    private var xml: Cached<Map<String,List<Broadcast>>>? = null
    private var xmlOwner = ""
    private var failedOwner=""
    private var failedUntil=0L
    private fun cacheKey(src:Source,item:Entry)=src.key+src.guideUrls+"\n"+item.url
    fun cached(src:Source,item:Entry):Schedule?=synchronized(short){
        short[cacheKey(src,item)]?.takeIf{it.expires>System.currentTimeMillis()}?.value
    }
    private val regional=mutableMapOf<String,Cached<Map<String,List<Broadcast>>>>()
    private fun fallback(src:Source,item:Entry,now:Long,force:Boolean):Schedule? {
        val region=RegionalGuide.region(item)?:return null
        val first=regionalRows(src,if(region=="CN")"backup" else region,now,force)
        val name=RegionalGuide.key(item.title)
        val id=RegionalGuide.key(item.guideId)
        val main=first[name]?:first[id]
        if(main!=null && main.any{now in it.start until it.end})return Schedule(main)
        if(region!="CN" || Thread.currentThread().isInterrupted)return main?.let{Schedule(it)}
        val backup=regionalRows(src,"CN",now,force)
        return (backup[name]?:backup[id])?.takeIf{rows->rows.any{it.end>now}}?.let{Schedule(it)}?:main?.let{Schedule(it)}
    }
    private fun regionalRows(src:Source,region:String,now:Long,force:Boolean):Map<String,List<Broadcast>>{
        if(force || (regional[region]?.expires?:0L)<=now){
            val rows=runCatching{src.read(if(region=="backup")RegionalGuide.chinaBackup else RegionalGuide.url(region)){parse(it,now,region!="backup")}}.getOrNull()
            if(Thread.currentThread().isInterrupted)return emptyMap()
            regional[region]=Cached(rows?:regional[region]?.value.orEmpty(),now+if(rows.isNullOrEmpty())120000L else 1800000L)
        }
        return regional[region]?.value.orEmpty()
    }
    private val format = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
    private fun time(raw: String?,localFeed:Boolean): Long {
        if (raw == null) return 0
        return runCatching {
            val zone = raw.drop(14).trim().ifEmpty { "Z" }
            // These regional feeds encode local wall time with a zero offset.
            val offset=if(localFeed && zone=="+0000")ZoneOffset.ofHours(8) else ZoneOffset.of(zone)
            LocalDateTime.parse(raw.take(14),format).toInstant(offset).toEpochMilli()
        }.getOrDefault(0)
    }
    private fun norm(s:String) = s.lowercase().filter { it.isLetterOrDigit() }
    private fun parse(input:InputStream, now:Long,localFeed:Boolean=false):Map<String,List<Broadcast>> {
        val buf = input.buffered()
        buf.mark(2)
        val gzip = buf.read()==31 && buf.read()==139
        buf.reset()
        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL,false)
        parser.setInput(if (gzip) GZIPInputStream(buf) else buf,null)
        val data = mutableMapOf<String,MutableList<Broadcast>>()
        val aliases = mutableMapOf<String,String>()
        var id = ""
        var channel = ""
        var start = 0L
        var end = 0L
        var count = 0
        while (parser.next() != XmlPullParser.END_DOCUMENT) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            if (parser.eventType != XmlPullParser.START_TAG) continue
            when(parser.name) {
                "channel" -> channel = parser.getAttributeValue(null,"id").orEmpty()
                "display-name" -> { val name=parser.nextText(); aliases[norm(name)]=channel; RegionalGuide.key(name).takeIf{it.isNotEmpty()}?.let{aliases.putIfAbsent(it,channel)} }
                "programme" -> {
                    id = parser.getAttributeValue(null,"channel").orEmpty()
                    start = time(parser.getAttributeValue(null,"start"),localFeed)
                    end = time(parser.getAttributeValue(null,"stop"),localFeed)
                }
                "title" -> if (id.isNotBlank() && start > 0 && end > now-1800000 && start < now+14400000 && end>start) {
                    val title = parser.nextText().trim()
                    if (title.isNotEmpty()) data.getOrPut(id){mutableListOf()}.add(Broadcast(start,end,title))
                    id = ""
                    if (++count >= 50000) break
                }
            }
        }
        data.values.forEach { it.sortBy { row -> row.start } }
        aliases.forEach { (alias,key) -> data[key]?.let { data.putIfAbsent(alias,it) } }
        return data
    }

    // Called only from the guide's serial executor. Never request a video URL.
    fun get(src:Source, item:Entry,force:Boolean=false):Schedule {
        val now = System.currentTimeMillis()
        val owner=src.key+src.guideUrls
        val key = cacheKey(src,item)
        if(!force)cached(src,item)?.let{return it}
        val primary = try {
            val shows = if (src.xtream) runCatching { src.shortGuide(item) }.getOrElse {
                if (src.guideUrls.isBlank() || src.guideUrls == "[]") throw it else emptyList()
            } else emptyList()
            if (shows.isNotEmpty()) Schedule(shows) else {
                val urls = runCatching {
                    val a = JSONArray(src.guideUrls)
                    List(a.length()) { a.optString(it) }
                }.getOrDefault(listOf(src.guideUrls)).filter { it.startsWith("https://") || src.http && it.startsWith("http://") }
                if (urls.isEmpty()) Schedule(emptyList(),if (src.xtream) "暂无节目" else "未配置节目源")
                else {
                    if (force || xmlOwner != owner || (xml?.expires ?: 0) <= now) {
                        check(force || owner!=failedOwner || now>=failedUntil)
                        val map = mutableMapOf<String,List<Broadcast>>()
                        var success = false
                        for (url in urls) {
                            if (Thread.currentThread().isInterrupted) throw InterruptedException()
                            runCatching { src.read(url) { parse(it,now,RegionalGuide.regions.any{r->url==RegionalGuide.url(r.second)}) } }.onSuccess { map.putAll(it); success = true }
                        }
                        if(!success){failedOwner=owner;failedUntil=now+90000L;error("XMLTV unavailable")}
                        failedOwner=""
                        xml = Cached(map,now+1800000)
                        xmlOwner = owner
                    }
                    val map = xml!!.value
                    Schedule(map[item.guideId] ?: map[norm(item.guideId)] ?: map[norm(item.title)] ?: map[RegionalGuide.key(item.title)].orEmpty())
                }
            }
        } catch (_:Exception) { synchronized(short){short[key]?.value}?.takeIf { it.shows.isNotEmpty() }?.copy(status="指南加载失败") ?: Schedule(emptyList(),"指南加载失败") }
        val result=if(primary.shows.none{it.end>now} && !Thread.currentThread().isInterrupted)
            fallback(src,item,now,force)?:primary else primary
        if (!Thread.currentThread().isInterrupted)
            synchronized(short){short[key] = Cached(result,System.currentTimeMillis() + if (result.shows.isEmpty()) 60000L else 300000L)}
        return result
    }
}
