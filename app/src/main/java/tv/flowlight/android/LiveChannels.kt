package tv.flowlight.android

/** The catalog keeps all original records on disk. Only its browsing projection is grouped. */
internal object LiveChannels {
    private val whitespace=Regex("""\s+""")
    private val separator=Regex("""^#{3,}.*#{3,}$""")
    private val numbered=Regex("""(?i)^cctv[ -]?(\d{1,2})(?=\D|$)""")
    fun merge(raw:List<Entry>):List<Entry>{
        val groups=linkedMapOf<Pair<String,String>,MutableList<Entry>>()
        for(item in raw){
            if(separator.matches(item.title.trim()))continue
            val name=item.title.trim().lowercase().replace(whitespace," ")
                .replace(numbered){"cctv"+it.groupValues[1]}
            val key=item.group to (if(name.isEmpty() || name=="频道")item.url else name)
            groups.getOrPut(key){ArrayList(1)}.add(item)
        }
        return groups.values.map{group->
            if(group.size==1)group.first() else {
                val unique=group.distinctBy{it.url}
                val first=unique.first()
                Entry(first.title,first.url,first.group,true,
                    guideId=group.firstOrNull{it.guideId.isNotBlank()}?.guideId.orEmpty(),
                    poster=group.firstOrNull{it.poster.isNotBlank()}?.poster.orEmpty(),
                    versions=if(unique.size>1)unique else emptyList())
            }
        }
    }
}
internal fun Entry.hasLine(address:String)=url==address || live && versions.any{it.url==address}
