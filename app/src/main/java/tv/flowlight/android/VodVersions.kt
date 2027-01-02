package tv.flowlight.android

import java.util.Locale

internal object VodVersions {
    private val language=Regex("""(?i)^(?:EAR|EAF|AF|EN|ENG|UK|US|FR|FRA|DE|GER|IT|ES|ESP|LAT|PT|BR|NL|AR|TR|RU|PL|RO|IN|HI|UR|CN|ZH|TW|HK|JP|JA|KR|KO|TH|VI|ID|SE|NO|FI|DK|GR|ALB|AL|BG|CZ|HU|FA|IR|HE|IL|PK|BD|BE|EX-YU|VOSTFR|VF|VFF|VFQ|VFI|VO|VF2|MULTI|MULTI-SUB|4K|UHD|FHD|HD|SD)\s*(?:[|:：]|\s[-–—])\s*""")
    private val tag=Regex("""(?i)(?:\s*[\[【(（]|[\s._|–-]+)(?:4K|8K|2160P|1080[PI]|720P|480P|UHD|FHD|HD|SD|HDR10\+?|HDR|DV|HEVC|H[. ]?26[45]|X26[45]|BLU[- ]?RAY|WEB[- ]?DL|REMUX|IMAX|MULTI(?:[- ]?(?:SUBS?|AUDIO|DUB))?|VOSTFR|VOST|VFF|VFQ|VFI|VF|VO|SUBS?|DUB|MULTI-LANG|FR|EN|ENG|FRENCH|DUBBED|SUBBED|国语(?:版)?|粵語|粤语(?:版)?|中英双字|中文字幕|普通话|原声|双语|国粤双语|高清|超清|蓝光|英語|英语)(?:[\]】)）])?\s*$""")
    private val year=Regex("""(?:\s+[-–—]?\s*|[\[(（])((?:19|20)\d{2})[\])）]?$""")
    private val season=Regex("""(?i)(?:\b(?:season\s*|S)\d{1,3}(?:E\d+)?\b|第[一二三四五六七八九十百\d]+[季集部])""")
    private val spaces=Regex("""\s+""")
    private val metaYear=Regex("""^(?:19|20)\d{2}\b""")
    private fun clean(item:Entry):Pair<String,String> {
        var name=item.title.trim().replace('：',':')
        var date=metaYear.find(item.meta)?.value.orEmpty()
        while(true) {
            val before=name
            name=language.replaceFirst(name,"").trim()
            name=tag.replaceFirst(name,"").trim().trimEnd('-','–','|').trim()
            val match=year.find(name)
            if(match!=null && match.range.first>0 && (date.isEmpty() || date==match.groupValues[1])){
                date=match.groupValues[1]
                name=name.take(match.range.first).trimEnd()
            }
            if(name==before || name.isBlank())break
        }
        return name.ifBlank {item.title}.replace(spaces," ") to date
    }
    private val punctuation=Regex("""[\s.:_–—-]+""")
    private val credit=Regex("""★\s*([0-9.]+)""")
    private class Bucket(val title:String,val lang:String,val year:String,val rating:String,var id:String){
        val items=ArrayList<Entry>(1)
    }
    fun group(items:List<Entry>):List<Entry> {
        val groups=ArrayList<Bucket>()
        val index=HashMap<String,Bucket>()
        for(item in items){
            if(Thread.currentThread().isInterrupted) throw InterruptedException()
            val (name,date)=clean(item)
            val lower=name.lowercase(Locale.ROOT)
            val normalized=lower.replace(punctuation," ").trim()
            val parts=season.findAll(lower).joinToString {it.value}
            val languageCode=language.find(item.title.trim())?.value?.takeWhile {it.isLetter()}?.uppercase(Locale.ROOT).orEmpty()
            val lang=if(languageCode in listOf("EAR","EAF")) "AR" else languageCode
            val stem=lower.substringBefore(':').trim().replace(punctuation," ")
            val id=item.tmdb
            val rating=credit.find(item.meta)?.groupValues?.get(1).orEmpty()
            val titleKey="n:$normalized|$date"
            val idKey=if(id.isEmpty()) null else "i:$id|$parts"
            val art=item.poster.substringBefore('?').substringAfterLast('/')
            val artKey=if(art.length>=16 && art.length<128 && art.none {it=='='} &&
                !art.contains("default",true) && !art.contains("placeholder",true)) "p:$art|$parts|$stem" else null
            val aliasKey=if(date.isNotEmpty() && stem.length>=6 && lang.isNotEmpty()) "a:$stem|$date|$parts" else null
            fun compatible(b:Bucket)= (id.isEmpty() || b.id.isEmpty() || id==b.id) &&
                (date.isEmpty() || b.year.isEmpty() || b.year==date)
            val bucket=idKey?.let(index::get)
                ?: index[titleKey]?.takeIf(::compatible)
                ?: artKey?.let(index::get)?.takeIf(::compatible)
                ?: aliasKey?.let(index::get)?.takeIf { other ->
                    compatible(other) && other.lang!=lang &&
                        (lower==stem || other.title.lowercase(Locale.ROOT)==stem ||
                            rating.isNotEmpty() && rating==other.rating)
                }
                ?: Bucket(name,lang,date,rating,id).also(groups::add)
            if(idKey!=null){index[idKey]=bucket;bucket.id=id}
            index[titleKey]=bucket
            if(artKey!=null)index[artKey]=bucket
            if(aliasKey!=null)index.putIfAbsent(aliasKey,bucket)
            bucket.items.add(item)
        }
        return groups.map { group ->
            val bucket=group.items
            val versions=if(bucket.size==1) bucket else bucket.distinctBy {it.mediaId.ifBlank {it.url}}
            val first=versions.first()
            if(versions.size==1) first else {
                val (name,date)=clean(versions.firstOrNull { it.title.startsWith("EN - ",true) } ?: first)
                Entry(name,poster=versions.firstOrNull {it.poster.isNotBlank()}?.poster.orEmpty(),
                    meta=listOfNotNull(date.takeIf {it.isNotEmpty()},versions.size.toString()+" 个版本").joinToString(" · "),
                    versions=versions)
            }
        }
    }
}
