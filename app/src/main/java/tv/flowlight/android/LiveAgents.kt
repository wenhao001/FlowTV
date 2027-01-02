package tv.flowlight.android

import android.content.SharedPreferences

internal class LiveAgents(private val prefs:SharedPreferences, owner:String) {
    companion object {
        val names=listOf("IPTV Smarters","VLC","TiviMate","Chrome 120")
        val values=listOf("IPTVSmartersPro","VLC/3.0.21 LibVLC/3.0.21","TiviMate/5.1.6",
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36")
        const val setting="xtreamAgent"
        fun mode(p:SharedPreferences)=p.getInt(setting,-1).takeIf {it in values.indices} ?: -1
        fun label(p:SharedPreferences)=names.getOrNull(mode(p)) ?: "自动"
    }
    private val key=owner+".liveAgent"
    private val mode=mode(prefs)
    private val order=if(mode>=0) listOf(mode) else
        (listOfNotNull(prefs.getInt(key,-1).takeIf {it in values.indices}) + values.indices).distinct()
    @Volatile private var index=0
    val value get()=values[order[index]]
    val name get()=names[order[index]]
    fun advance():Boolean {
        if(index==order.lastIndex) return false
        index++
        return true
    }
    fun success(){
        if(mode<0 && prefs.getInt(key,-1)!=order[index]) prefs.edit().putInt(key,order[index]).apply()
    }
}
